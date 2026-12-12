package io.keyvault.identity;

import io.keyvault.audit.AuditService;
import io.keyvault.common.ApiException;
import io.keyvault.policy.BudgetService;
import io.keyvault.token.TokenService;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class EmployeeService {

    private final AppUserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final AuditService auditService;
    private final NamedParameterJdbcTemplate jdbc;

    public EmployeeService(AppUserRepository userRepository,
                           DepartmentRepository departmentRepository,
                           PasswordEncoder passwordEncoder,
                           TokenService tokenService,
                           AuditService auditService,
                           NamedParameterJdbcTemplate jdbc) {
        this.userRepository = userRepository;
        this.departmentRepository = departmentRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.auditService = auditService;
        this.jdbc = jdbc;
    }

    public List<EmployeeView> list() {
        return jdbc.query("""
                select u.id, u.employee_code, u.full_name, u.email, u.role, u.status,
                       u.created_at, u.offboarded_at,
                       d.id as department_id, d.name as department_name,
                       (select count(*) from virtual_tokens t
                          where t.user_id = u.id and t.revoked_at is null
                            and (t.expires_at is null or t.expires_at > :now)) as active_keys,
                       (select coalesce(sum(l.cost_usd), 0) from request_logs l
                          where l.user_id = u.id and l.created_at >= :month_start
                            and l.decision = 'ALLOWED') as spend_mtd,
                       (select count(*) from request_logs l
                          where l.user_id = u.id and l.created_at >= :since) as requests_30d
                from app_users u
                join departments d on d.id = u.department_id
                order by u.employee_code
                """, new MapSqlParameterSource()
                .addValue("now", Timestamp.from(Instant.now()))
                .addValue("month_start", Timestamp.from(BudgetService.monthStart()))
                .addValue("since", Timestamp.from(Instant.now().minusSeconds(30L * 24 * 3600))),
                (rs, rowNum) -> map(rs));
    }

    @Transactional
    public EmployeeView create(CreateEmployeeRequest request, AppUser actor) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String employeeCode = request.employeeCode().trim().toUpperCase(Locale.ROOT);
        if (userRepository.findByEmailIgnoreCase(email).isPresent()) {
            throw ApiException.conflict("email_taken", "An employee with that email already exists");
        }
        if (userRepository.findByEmployeeCode(employeeCode).isPresent()) {
            throw ApiException.conflict("employee_code_taken", "That employee code is already in use");
        }
        if (request.password() == null || request.password().length() < 12) {
            throw ApiException.badRequest("weak_password", "Temporary password must be at least 12 characters");
        }
        Department department = departmentRepository.findById(request.departmentId())
                .orElseThrow(() -> ApiException.badRequest("unknown_department", "Department not found"));

        AppUser user = new AppUser();
        user.setEmployeeCode(employeeCode);
        user.setEmail(email);
        user.setFullName(request.fullName().trim());
        user.setDepartment(department);
        user.setRole(request.role() == null ? Role.EMPLOYEE : request.role());
        user.setStatus(UserStatus.ACTIVE);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        userRepository.saveAndFlush(user);

        auditService.record(actor.getId(), actor.getEmail(), "EMPLOYEE_CREATED", "USER",
                user.getId().toString(), "employeeCode=" + employeeCode + ", department=" + department.getCode(),
                null);
        return find(user.getId());
    }

    @Transactional
    public EmployeeView updateStatus(UUID userId, String rawStatus, String reason, AppUser actor) {
        if (userId.equals(actor.getId())) {
            throw ApiException.badRequest("self_modification", "You cannot change your own account status");
        }
        AppUser user = userRepository.findById(userId)
                .orElseThrow(() -> ApiException.notFound("Employee not found"));
        UserStatus status;
        try {
            status = UserStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            throw ApiException.badRequest("invalid_status", "Status must be ACTIVE, SUSPENDED or OFFBOARDED");
        }

        user.setStatus(status);
        user.setUpdatedAt(Instant.now());
        int revoked = 0;
        if (status == UserStatus.ACTIVE) {
            user.setOffboardedAt(null);
        } else {
            if (status == UserStatus.OFFBOARDED) {
                user.setOffboardedAt(Instant.now());
            }
            revoked = tokenService.revokeAllForUser(user,
                    reason == null ? "Account " + status.name().toLowerCase(Locale.ROOT) : reason, actor);
        }
        userRepository.saveAndFlush(user);

        auditService.record(actor.getId(), actor.getEmail(), "EMPLOYEE_STATUS_CHANGED", "USER",
                user.getId().toString(), "status=" + status.name() + ", revokedKeys=" + revoked
                        + (reason == null ? "" : ", reason=" + reason), null);
        return find(user.getId());
    }

    public EmployeeView find(UUID id) {
        List<EmployeeView> rows = jdbc.query("""
                select u.id, u.employee_code, u.full_name, u.email, u.role, u.status,
                       u.created_at, u.offboarded_at,
                       d.id as department_id, d.name as department_name,
                       (select count(*) from virtual_tokens t
                          where t.user_id = u.id and t.revoked_at is null
                            and (t.expires_at is null or t.expires_at > :now)) as active_keys,
                       (select coalesce(sum(l.cost_usd), 0) from request_logs l
                          where l.user_id = u.id and l.created_at >= :month_start
                            and l.decision = 'ALLOWED') as spend_mtd,
                       (select count(*) from request_logs l
                          where l.user_id = u.id and l.created_at >= :since) as requests_30d
                from app_users u
                join departments d on d.id = u.department_id
                where u.id = :id
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("now", Timestamp.from(Instant.now()))
                .addValue("month_start", Timestamp.from(BudgetService.monthStart()))
                .addValue("since", Timestamp.from(Instant.now().minusSeconds(30L * 24 * 3600))),
                (rs, rowNum) -> map(rs));
        if (rows.isEmpty()) {
            throw ApiException.notFound("Employee not found");
        }
        return rows.get(0);
    }

    public List<DepartmentView> departments() {
        return jdbc.query("""
                select d.id, d.code, d.name, d.monthly_budget_usd,
                       count(distinct u.id) as employees,
                       coalesce(sum(case when l.decision = 'ALLOWED' then l.cost_usd else 0 end), 0) as spend
                from departments d
                left join app_users u on u.department_id = d.id
                left join request_logs l on l.user_id = u.id and l.created_at >= :month_start
                group by d.id, d.code, d.name, d.monthly_budget_usd
                order by d.name
                """, new MapSqlParameterSource("month_start", Timestamp.from(BudgetService.monthStart())),
                (rs, rowNum) -> {
                    BigDecimal budget = rs.getBigDecimal("monthly_budget_usd");
                    BigDecimal spend = rs.getBigDecimal("spend");
                    double utilization = budget.signum() == 0 ? 0
                            : spend.multiply(BigDecimal.valueOf(100))
                                    .divide(budget, 2, RoundingMode.HALF_UP).doubleValue();
                    return new DepartmentView(rs.getObject("id", UUID.class), rs.getString("code"),
                            rs.getString("name"), budget, rs.getLong("employees"), spend, utilization);
                });
    }

    @Transactional
    public DepartmentView createDepartment(CreateDepartmentRequest request, AppUser actor) {
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        if (departmentRepository.findByCode(code).isPresent()) {
            throw ApiException.conflict("department_exists", "That department code already exists");
        }
        Department department = new Department(code, request.name().trim(),
                request.monthlyBudgetUsd() == null ? BigDecimal.ZERO : request.monthlyBudgetUsd());
        departmentRepository.saveAndFlush(department);
        auditService.record(actor.getId(), actor.getEmail(), "DEPARTMENT_CREATED", "DEPARTMENT",
                department.getId().toString(), "code=" + code, null);
        return departments().stream()
                .filter(d -> d.id().equals(department.getId()))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Department not found"));
    }

    @Transactional
    public DepartmentView updateBudget(UUID departmentId, BigDecimal monthlyBudgetUsd, AppUser actor) {
        Department department = departmentRepository.findById(departmentId)
                .orElseThrow(() -> ApiException.notFound("Department not found"));
        if (monthlyBudgetUsd == null || monthlyBudgetUsd.signum() < 0) {
            throw ApiException.badRequest("invalid_budget", "Budget must be zero or greater");
        }
        BigDecimal previous = department.getMonthlyBudgetUsd();
        department.setMonthlyBudgetUsd(monthlyBudgetUsd);
        departmentRepository.saveAndFlush(department);
        auditService.record(actor.getId(), actor.getEmail(), "DEPARTMENT_BUDGET_UPDATED", "DEPARTMENT",
                departmentId.toString(), "from=" + previous + ", to=" + monthlyBudgetUsd, null);
        return departments().stream()
                .filter(d -> d.id().equals(departmentId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Department not found"));
    }

    private EmployeeView map(ResultSet rs) throws SQLException {
        Timestamp offboarded = rs.getTimestamp("offboarded_at");
        return new EmployeeView(
                rs.getObject("id", UUID.class),
                rs.getString("employee_code"),
                rs.getString("full_name"),
                rs.getString("email"),
                rs.getObject("department_id", UUID.class),
                rs.getString("department_name"),
                rs.getString("role"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                offboarded == null ? null : offboarded.toInstant(),
                rs.getLong("active_keys"),
                rs.getLong("requests_30d"),
                rs.getBigDecimal("spend_mtd").setScale(2, RoundingMode.HALF_UP)
        );
    }

    public record EmployeeView(UUID id, String employeeCode, String fullName, String email,
                               UUID departmentId, String department, String role, String status,
                               Instant createdAt, Instant offboardedAt, long activeKeys,
                               long requests30d, BigDecimal spendMtd) {
    }

    public record DepartmentView(UUID id, String code, String name, BigDecimal monthlyBudgetUsd,
                                 long employees, BigDecimal spendMtd, double utilizationPct) {
    }

    public record CreateEmployeeRequest(String employeeCode, String fullName, String email,
                                        UUID departmentId, Role role, String password) {
    }

    public record CreateDepartmentRequest(String code, String name, BigDecimal monthlyBudgetUsd) {
    }
}
