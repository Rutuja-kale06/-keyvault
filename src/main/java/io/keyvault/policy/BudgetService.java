package io.keyvault.policy;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class BudgetService {

    private final JdbcTemplate jdbc;

    public BudgetService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static Instant monthStart() {
        return LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    public BigDecimal departmentMonthSpend(UUID departmentId) {
        BigDecimal value = jdbc.queryForObject("""
                select coalesce(sum(l.cost_usd), 0)
                from request_logs l
                join app_users u on u.id = l.user_id
                where u.department_id = ?
                  and l.created_at >= ?
                  and l.decision = 'ALLOWED'
                """, BigDecimal.class, departmentId, java.sql.Timestamp.from(monthStart()));
        return value == null ? BigDecimal.ZERO : value;
    }

    public BigDecimal userMonthSpend(UUID userId) {
        BigDecimal value = jdbc.queryForObject("""
                select coalesce(sum(l.cost_usd), 0)
                from request_logs l
                where l.user_id = ? and l.created_at >= ? and l.decision = 'ALLOWED'
                """, BigDecimal.class, userId, java.sql.Timestamp.from(monthStart()));
        return value == null ? BigDecimal.ZERO : value;
    }

    public BigDecimal tokenMonthSpend(UUID tokenId) {
        BigDecimal value = jdbc.queryForObject("""
                select coalesce(sum(l.cost_usd), 0)
                from request_logs l
                where l.token_id = ? and l.created_at >= ? and l.decision = 'ALLOWED'
                """, BigDecimal.class, tokenId, java.sql.Timestamp.from(monthStart()));
        return value == null ? BigDecimal.ZERO : value;
    }

    public BigDecimal departmentBudget(UUID departmentId) {
        BigDecimal value = jdbc.queryForObject(
                "select monthly_budget_usd from departments where id = ?", BigDecimal.class, departmentId);
        return value == null ? BigDecimal.ZERO : value;
    }
}
