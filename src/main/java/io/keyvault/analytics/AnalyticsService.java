package io.keyvault.analytics;

import io.keyvault.anomaly.AnomalyAlert;
import io.keyvault.anomaly.AnomalyService;
import io.keyvault.common.ApiException;
import io.keyvault.policy.BudgetService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AnalyticsService {

    private static final String REQUEST_SELECT = """
            select l.id, l.created_at, l.request_id, l.model, l.status_code, l.decision, l.denial_reason,
                   l.prompt_tokens, l.completion_tokens, l.cost_usd, l.latency_ms, l.client_ip,
                   l.endpoint, l.method,
                   u.full_name as employee_name, u.employee_code, d.name as department_name,
                   t.name as token_name, t.token_prefix, p.display_name as provider_name
            from request_logs l
            left join app_users u on u.id = l.user_id
            left join departments d on d.id = u.department_id
            left join virtual_tokens t on t.id = l.token_id
            left join providers p on p.id = l.provider_id
            """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final AnomalyService anomalyService;

    public AnalyticsService(JdbcTemplate jdbc, NamedParameterJdbcTemplate namedJdbc, AnomalyService anomalyService) {
        this.jdbc = jdbc;
        this.namedJdbc = namedJdbc;
        this.anomalyService = anomalyService;
    }

    public Overview overview(int rangeDays) {
        int days = Math.min(Math.max(rangeDays, 1), 90);
        Instant now = Instant.now();
        Instant last24h = now.minus(Duration.ofHours(24));
        Instant previous24h = now.minus(Duration.ofHours(48));

        long requests24h = count("select count(*) from request_logs where created_at >= ?", Timestamp.from(last24h));
        long previous = count("select count(*) from request_logs where created_at >= ? and created_at < ?",
                Timestamp.from(previous24h), Timestamp.from(last24h));
        double delta = previous == 0 ? (requests24h > 0 ? 100.0 : 0.0)
                : ((requests24h - previous) * 100.0 / previous);
        long denied24h = count("select count(*) from request_logs where decision = 'DENIED' and created_at >= ?",
                Timestamp.from(last24h));
        long upstreamErrors24h = count(
                "select count(*) from request_logs where decision = 'UPSTREAM_ERROR' and created_at >= ?",
                Timestamp.from(last24h));

        long activeEmployees = count("select count(*) from app_users where status = 'ACTIVE'");
        long activeKeys = count("select count(*) from virtual_tokens where revoked_at is null "
                + "and (expires_at is null or expires_at > ?)", Timestamp.from(now));

        BigDecimal spendMtd = decimal("select coalesce(sum(cost_usd), 0) from request_logs "
                + "where created_at >= ? and decision = 'ALLOWED'", Timestamp.from(BudgetService.monthStart()));
        BigDecimal monthlyBudget = decimal("select coalesce(sum(monthly_budget_usd), 0) from departments");
        double budgetUtilization = monthlyBudget.signum() == 0 ? 0
                : spendMtd.multiply(BigDecimal.valueOf(100))
                        .divide(monthlyBudget, 2, RoundingMode.HALF_UP).doubleValue();

        double errorRate = requests24h == 0 ? 0
                : (denied24h + upstreamErrors24h) * 100.0 / requests24h;

        List<Integer> latencies = jdbc.query(
                "select latency_ms from request_logs where created_at >= ? order by latency_ms limit 5000",
                (rs, rowNum) -> rs.getInt(1), Timestamp.from(last24h));
        int p95 = percentile(latencies, 95);

        long total30d = count("select count(*) from request_logs where created_at >= ?",
                Timestamp.from(now.minus(Duration.ofDays(30))));

        Kpis kpis = new Kpis(requests24h, round(delta), activeEmployees, activeKeys, spendMtd.setScale(2, RoundingMode.HALF_UP),
                monthlyBudget.setScale(2, RoundingMode.HALF_UP), budgetUtilization, round(errorRate), denied24h,
                p95, anomalyService.openCount(), total30d);

        return new Overview(now, days, kpis, series(days), topModels(days), departments(),
                recentDenials(6), recentAlerts(5));
    }

    public List<DailyPoint> series(int days) {
        Instant from = LocalDate.now(ZoneOffset.UTC).minusDays(days - 1L)
                .atStartOfDay().toInstant(ZoneOffset.UTC);
        Map<LocalDate, DailyPoint> points = new LinkedHashMap<>();
        for (int i = days - 1; i >= 0; i--) {
            LocalDate date = LocalDate.now(ZoneOffset.UTC).minusDays(i);
            points.put(date, new DailyPoint(date.toString(), 0, 0, BigDecimal.ZERO));
        }
        jdbc.query("""
                select cast(created_at as date) as usage_day,
                       count(*) as total,
                       sum(case when decision = 'DENIED' then 1 else 0 end) as denied,
                       coalesce(sum(cost_usd), 0) as cost
                from request_logs
                where created_at >= ?
                group by cast(created_at as date)
                order by usage_day
                """, rs -> {
            java.sql.Date day = rs.getDate("usage_day");
            if (day == null) {
                return;
            }
            LocalDate date = day.toLocalDate();
            DailyPoint previous = points.getOrDefault(date, new DailyPoint(date.toString(), 0, 0, BigDecimal.ZERO));
            points.put(date, new DailyPoint(date.toString(),
                    previous.requests() + rs.getLong("total"),
                    previous.denied() + rs.getLong("denied"),
                    previous.costUsd().add(rs.getBigDecimal("cost"))));
        }, Timestamp.from(from));
        return new ArrayList<>(points.values());
    }

    public List<ModelUsage> topModels(int days) {
        Instant from = Instant.now().minus(Duration.ofDays(days));
        return jdbc.query("""
                select l.model, p.display_name as provider_name, count(*) as requests,
                       coalesce(sum(l.cost_usd), 0) as cost,
                       coalesce(sum(l.prompt_tokens + l.completion_tokens), 0) as tokens
                from request_logs l
                left join providers p on p.id = l.provider_id
                where l.created_at >= ? and l.model is not null and l.decision = 'ALLOWED'
                group by l.model, p.display_name
                order by requests desc
                limit 8
                """, (rs, rowNum) -> new ModelUsage(
                rs.getString("model"),
                rs.getString("provider_name"),
                rs.getLong("requests"),
                rs.getLong("tokens"),
                rs.getBigDecimal("cost").setScale(2, RoundingMode.HALF_UP)
        ), Timestamp.from(from));
    }

    public List<DepartmentUsage> departments() {
        return jdbc.query("""
                select d.id, d.name, d.monthly_budget_usd as budget,
                       coalesce(sum(case when l.decision = 'ALLOWED' then l.cost_usd else 0 end), 0) as spend,
                       count(l.id) as requests
                from departments d
                left join app_users u on u.department_id = d.id
                left join request_logs l on l.user_id = u.id and l.created_at >= ?
                group by d.id, d.name, d.monthly_budget_usd
                order by spend desc
                """, (rs, rowNum) -> {
            BigDecimal budget = rs.getBigDecimal("budget");
            BigDecimal spend = rs.getBigDecimal("spend");
            double utilization = budget.signum() == 0 ? 0
                    : spend.multiply(BigDecimal.valueOf(100)).divide(budget, 2, RoundingMode.HALF_UP).doubleValue();
            return new DepartmentUsage(rs.getObject("id", UUID.class), rs.getString("name"), budget,
                    spend.setScale(2, RoundingMode.HALF_UP), utilization, rs.getLong("requests"));
        }, Timestamp.from(BudgetService.monthStart()));
    }

    public List<RequestRow> recentDenials(int limit) {
        return namedJdbc.query(REQUEST_SELECT + " where l.decision = 'DENIED' order by l.created_at desc limit "
                + Math.min(Math.max(limit, 1), 50), new MapSqlParameterSource(), requestRowMapper());
    }

    public List<AlertView> recentAlerts(int limit) {
        return anomalyService.recent().stream().limit(limit)
                .map(a -> new AlertView(a.getId(), a.getSeverity().name(), a.getStatus().name(),
                        a.getMessage(), a.getCreatedAt()))
                .toList();
    }

    public PageResult<RequestRow> requests(String decision, String model, UUID userId, String providerCode,
                                           Instant from, Instant to, String query, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        StringBuilder where = new StringBuilder(" where 1 = 1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (decision != null && !decision.isBlank()) {
            where.append(" and l.decision = :decision");
            params.addValue("decision", decision.trim().toUpperCase());
        }
        if (model != null && !model.isBlank()) {
            where.append(" and l.model = :model");
            params.addValue("model", model.trim());
        }
        if (userId != null) {
            where.append(" and l.user_id = :userId");
            params.addValue("userId", userId);
        }
        if (providerCode != null && !providerCode.isBlank()) {
            where.append(" and p.code = :providerCode");
            params.addValue("providerCode", providerCode.trim());
        }
        if (from != null) {
            where.append(" and l.created_at >= :from");
            params.addValue("from", Timestamp.from(from));
        }
        if (to != null) {
            where.append(" and l.created_at <= :to");
            params.addValue("to", Timestamp.from(to));
        }
        if (query != null && !query.isBlank()) {
            where.append(" and (lower(u.full_name) like :q or lower(u.employee_code) like :q "
                    + "or lower(l.request_id) like :q or lower(l.model) like :q or lower(t.name) like :q)");
            params.addValue("q", "%" + query.trim().toLowerCase() + "%");
        }

        Long total = namedJdbc.queryForObject("select count(*) from request_logs l "
                + "left join app_users u on u.id = l.user_id "
                + "left join virtual_tokens t on t.id = l.token_id "
                + "left join providers p on p.id = l.provider_id " + where, params, Long.class);

        params.addValue("limit", safeSize);
        params.addValue("offset", (long) safePage * safeSize);
        List<RequestRow> rows = namedJdbc.query(REQUEST_SELECT + where
                + " order by l.created_at desc limit :limit offset :offset", params, requestRowMapper());
        return new PageResult<>(rows, total == null ? 0 : total, safePage, safeSize);
    }

    public RequestRow request(UUID id) {
        List<RequestRow> rows = namedJdbc.query(REQUEST_SELECT + " where l.id = :id",
                new MapSqlParameterSource("id", id), requestRowMapper());
        if (rows.isEmpty()) {
            throw ApiException.notFound("Request not found");
        }
        return rows.get(0);
    }

    private org.springframework.jdbc.core.RowMapper<RequestRow> requestRowMapper() {
        return (rs, rowNum) -> new RequestRow(
                rs.getObject("id", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getString("request_id"),
                rs.getString("employee_name"),
                rs.getString("employee_code"),
                rs.getString("department_name"),
                rs.getString("token_name"),
                rs.getString("token_prefix"),
                rs.getString("model"),
                rs.getString("provider_name"),
                rs.getInt("status_code"),
                rs.getString("decision"),
                rs.getString("denial_reason"),
                rs.getLong("prompt_tokens"),
                rs.getLong("completion_tokens"),
                rs.getBigDecimal("cost_usd") == null ? BigDecimal.ZERO : rs.getBigDecimal("cost_usd"),
                rs.getInt("latency_ms"),
                rs.getString("client_ip"),
                rs.getString("endpoint"),
                rs.getString("method")
        );
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private BigDecimal decimal(String sql, Object... args) {
        BigDecimal value = jdbc.queryForObject(sql, BigDecimal.class, args);
        return value == null ? BigDecimal.ZERO : value;
    }

    private static int percentile(List<Integer> values, int percentile) {
        if (values.isEmpty()) {
            return 0;
        }
        int index = (int) Math.ceil(percentile / 100.0 * values.size()) - 1;
        return values.get(Math.max(0, Math.min(index, values.size() - 1)));
    }

    private static double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    public record Overview(Instant generatedAt, int rangeDays, Kpis kpis, List<DailyPoint> series,
                           List<ModelUsage> topModels, List<DepartmentUsage> departments,
                           List<RequestRow> recentDenials, List<AlertView> alerts) {
    }

    public record Kpis(long requests24h, double requestsDeltaPct, long activeEmployees, long activeKeys,
                       BigDecimal spendMtd, BigDecimal monthlyBudget, double budgetUtilizationPct,
                       double errorRatePct, long denied24h, int p95LatencyMs, long openAlerts,
                       long totalRequests30d) {
    }

    public record DailyPoint(String date, long requests, long denied, BigDecimal costUsd) {
    }

    public record ModelUsage(String model, String provider, long requests, long tokens, BigDecimal costUsd) {
    }

    public record DepartmentUsage(UUID id, String name, BigDecimal budget, BigDecimal spendMtd,
                                  double utilizationPct, long requests) {
    }

    public record RequestRow(UUID id, Instant createdAt, String requestId, String employee,
                             String employeeCode, String department, String tokenName, String tokenPrefix,
                             String model, String provider, int statusCode, String decision,
                             String denialReason, long promptTokens, long completionTokens,
                             BigDecimal costUsd, int latencyMs, String clientIp, String endpoint,
                             String method) {
    }

    public record AlertView(UUID id, String severity, String status, String message, Instant createdAt) {
    }

    public record PageResult<T>(List<T> items, long total, int page, int size) {
    }
}
