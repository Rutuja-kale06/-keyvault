package io.keyvault.token;

import io.keyvault.policy.BudgetService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Component
public class TokenViews {

    private static final String SELECT = """
            select t.id, t.name, t.token_prefix, t.allowed_models, t.rate_limit_per_min,
                   t.monthly_budget_usd, t.ip_allowlist, t.expires_at, t.revoked_at, t.revoked_reason,
                   t.last_used_at, t.created_at,
                   u.full_name as owner_name, u.employee_code, u.email as owner_email,
                   d.name as department_name,
                   (select count(*) from request_logs l where l.token_id = t.id and l.created_at >= :since) as requests_30d,
                   (select coalesce(sum(l.cost_usd), 0) from request_logs l
                     where l.token_id = t.id and l.created_at >= :month_start and l.decision = 'ALLOWED') as spend_mtd
            from virtual_tokens t
            join app_users u on u.id = t.user_id
            join departments d on d.id = u.department_id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public TokenViews(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<TokenSummary> list(UUID ownerId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("since", Timestamp.from(Instant.now().minusSeconds(30L * 24 * 3600)))
                .addValue("month_start", Timestamp.from(BudgetService.monthStart()));
        String sql = SELECT + (ownerId == null ? "" : " where t.user_id = :owner")
                + " order by t.created_at desc";
        if (ownerId != null) {
            params.addValue("owner", ownerId);
        }
        return jdbc.query(sql, params, this::map);
    }

    public TokenSummary one(UUID id) {
        List<TokenSummary> rows = jdbc.query(SELECT + " where t.id = :id",
                new MapSqlParameterSource("id", id)
                        .addValue("since", Timestamp.from(Instant.now().minusSeconds(30L * 24 * 3600)))
                        .addValue("month_start", Timestamp.from(BudgetService.monthStart())),
                this::map);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private TokenSummary map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Instant expiresAt = instant(rs, "expires_at");
        Instant revokedAt = instant(rs, "revoked_at");
        String status;
        if (revokedAt != null) {
            status = "REVOKED";
        } else if (expiresAt != null && expiresAt.isBefore(Instant.now())) {
            status = "EXPIRED";
        } else {
            status = "ACTIVE";
        }
        String allowedModels = rs.getString("allowed_models");
        List<String> models = allowedModels == null || allowedModels.isBlank()
                ? List.of("*")
                : Arrays.stream(allowedModels.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        return new TokenSummary(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("token_prefix"),
                rs.getString("owner_name"),
                rs.getString("owner_email"),
                rs.getString("employee_code"),
                rs.getString("department_name"),
                models,
                rs.getInt("rate_limit_per_min"),
                rs.getBigDecimal("monthly_budget_usd"),
                rs.getString("ip_allowlist"),
                status,
                expiresAt,
                revokedAt,
                rs.getString("revoked_reason"),
                instant(rs, "last_used_at"),
                instant(rs, "created_at"),
                rs.getLong("requests_30d"),
                rs.getBigDecimal("spend_mtd").setScale(2, java.math.RoundingMode.HALF_UP)
        );
    }

    private Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public record TokenSummary(UUID id, String name, String prefix, String ownerName, String ownerEmail,
                               String employeeCode, String department, List<String> allowedModels,
                               int rateLimitPerMinute, BigDecimal monthlyBudgetUsd, String ipAllowlist,
                               String status, Instant expiresAt, Instant revokedAt, String revokedReason,
                               Instant lastUsedAt, Instant createdAt, long requests30d, BigDecimal spendMtd) {
    }
}
