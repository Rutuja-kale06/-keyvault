package io.keyvault.bootstrap;

import io.keyvault.anomaly.AlertSeverity;
import io.keyvault.anomaly.AlertStatus;
import io.keyvault.anomaly.AnomalyAlert;
import io.keyvault.anomaly.AnomalyAlertRepository;
import io.keyvault.audit.AuditService;
import io.keyvault.credential.SecretStore;
import io.keyvault.identity.AppUser;
import io.keyvault.identity.AppUserRepository;
import io.keyvault.identity.Department;
import io.keyvault.identity.DepartmentRepository;
import io.keyvault.identity.Role;
import io.keyvault.identity.UserStatus;
import io.keyvault.policy.IpMatcher;
import io.keyvault.provider.AiModel;
import io.keyvault.provider.AiModelRepository;
import io.keyvault.provider.AuthType;
import io.keyvault.provider.Provider;
import io.keyvault.provider.ProviderCredential;
import io.keyvault.provider.ProviderCredentialRepository;
import io.keyvault.provider.ProviderRepository;
import io.keyvault.token.TokenService;
import io.keyvault.token.VirtualToken;
import io.keyvault.token.VirtualTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Seeds a coherent 30-day demo dataset so dashboards are meaningful on first launch.
 * Idempotent: does nothing once users exist.
 */
@Component
@ConditionalOnProperty(name = "keyvault.demo.seed", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final DepartmentRepository departmentRepository;
    private final AppUserRepository userRepository;
    private final ProviderRepository providerRepository;
    private final ProviderCredentialRepository credentialRepository;
    private final AiModelRepository modelRepository;
    private final VirtualTokenRepository tokenRepository;
    private final AnomalyAlertRepository alertRepository;
    private final TokenService tokenService;
    private final SecretStore secretStore;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final int port;

    public DemoDataSeeder(DepartmentRepository departmentRepository,
                          AppUserRepository userRepository,
                          ProviderRepository providerRepository,
                          ProviderCredentialRepository credentialRepository,
                          AiModelRepository modelRepository,
                          VirtualTokenRepository tokenRepository,
                          AnomalyAlertRepository alertRepository,
                          TokenService tokenService,
                          SecretStore secretStore,
                          AuditService auditService,
                          PasswordEncoder passwordEncoder,
                          JdbcTemplate jdbc,
                          @Value("${server.port:8080}") int port) {
        this.departmentRepository = departmentRepository;
        this.userRepository = userRepository;
        this.providerRepository = providerRepository;
        this.credentialRepository = credentialRepository;
        this.modelRepository = modelRepository;
        this.tokenRepository = tokenRepository;
        this.alertRepository = alertRepository;
        this.tokenService = tokenService;
        this.secretStore = secretStore;
        this.auditService = auditService;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.port = port;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userRepository.count() > 0) {
            log.info("Demo data already present; skipping seeding.");
            return;
        }
        log.info("Seeding KeyVault demo data...");
        Map<String, Department> departments = seedDepartments();
        Map<String, AppUser> users = seedUsers(departments);
        Map<String, Provider> providers = seedProviders();
        Map<String, AiModel> models = seedModels(providers);
        Map<String, VirtualToken> tokens = seedTokens(users);
        int rows = seedRequestHistory(users, tokens, providers, models);
        seedAlerts(users, tokens);
        seedAuditTrail(users, tokens);
        log.info("Seeded {} demo request records across {} virtual keys.", rows, tokens.size());
        log.info("Admin login: ops.admin@keyvault.io / Admin@12345");
    }

    private Map<String, Department> seedDepartments() {
        Map<String, Department> departments = new LinkedHashMap<>();
        departments.put("ENG", departmentRepository.save(
                new Department("ENG", "Engineering", new BigDecimal("2500.00"))));
        departments.put("AIR", departmentRepository.save(
                new Department("AIR", "AI Research", new BigDecimal("4000.00"))));
        departments.put("MKT", departmentRepository.save(
                new Department("MKT", "Marketing", new BigDecimal("600.00"))));
        departments.put("OPS", departmentRepository.save(
                new Department("OPS", "Platform Ops", new BigDecimal("1200.00"))));
        return departments;
    }

    private Map<String, AppUser> seedUsers(Map<String, Department> departments) {
        Map<String, AppUser> users = new LinkedHashMap<>();
        users.put("admin", user("EMP000", "Asha Menon", "ops.admin@keyvault.io",
                departments.get("OPS"), Role.ADMIN, UserStatus.ACTIVE, "Admin@12345"));
        users.put("prasad", user("EMP001", "Prasad Iyer", "prasad@keyvault.io",
                departments.get("ENG"), Role.EMPLOYEE, UserStatus.ACTIVE, "Employee@12345"));
        users.put("nikhil", user("EMP002", "Nikhil Rao", "nikhil@keyvault.io",
                departments.get("AIR"), Role.EMPLOYEE, UserStatus.ACTIVE, "Employee@12345"));
        users.put("sara", user("EMP003", "Sara Khan", "sara@keyvault.io",
                departments.get("MKT"), Role.EMPLOYEE, UserStatus.OFFBOARDED, "Employee@12345"));
        users.put("wei", user("EMP004", "Wei Chen", "wei@keyvault.io",
                departments.get("ENG"), Role.EMPLOYEE, UserStatus.ACTIVE, "Employee@12345"));
        users.put("ana", user("EMP005", "Ana Torres", "ana@keyvault.io",
                departments.get("AIR"), Role.EMPLOYEE, UserStatus.ACTIVE, "Employee@12345"));
        users.put("ravi", user("EMP006", "Ravi Kumar", "ravi@keyvault.io",
                departments.get("OPS"), Role.EMPLOYEE, UserStatus.ACTIVE, "Employee@12345"));
        AppUser offboarded = users.get("sara");
        offboarded.setOffboardedAt(Instant.now().minus(Duration.ofDays(3)));
        userRepository.save(offboarded);
        return users;
    }

    private AppUser user(String code, String name, String email, Department department,
                         Role role, UserStatus status, String password) {
        AppUser user = new AppUser();
        user.setEmployeeCode(code);
        user.setFullName(name);
        user.setEmail(email);
        user.setDepartment(department);
        user.setRole(role);
        user.setStatus(status);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setCreatedAt(Instant.now().minus(Duration.ofDays(120)));
        user.setUpdatedAt(Instant.now().minus(Duration.ofDays(120)));
        return userRepository.save(user);
    }

    private Map<String, Provider> seedProviders() {
        Map<String, Provider> providers = new LinkedHashMap<>();
        providers.put("openai", provider("openai", "OpenAI", "https://api.openai.com/v1",
                AuthType.BEARER, "Authorization", "Bearer", true));
        providers.put("anthropic", provider("anthropic", "Anthropic", "https://api.anthropic.com/v1",
                AuthType.HEADER, "x-api-key", null, true));
        Provider mock = provider("mock", "MockAI (sandbox)",
                "http://127.0.0.1:" + port + "/mock", AuthType.BEARER, "Authorization", "Bearer", true);
        providers.put("mock", mock);

        SecretStore.SealedSecret sealed = secretStore.seal("sk-mock-sandbox-9f3a11d2");
        ProviderCredential credential = new ProviderCredential();
        credential.setProvider(mock);
        credential.setLabel("Sandbox key");
        credential.setCiphertext(sealed.ciphertext());
        credential.setKeyVersion(sealed.keyVersion());
        credential.setLastFour(sealed.lastFour());
        credential.setActive(true);
        credential.setLastRotatedAt(Instant.now().minus(Duration.ofDays(12)));
        credential.setCreatedAt(Instant.now().minus(Duration.ofDays(12)));
        credentialRepository.save(credential);
        return providers;
    }

    private Provider provider(String code, String displayName, String baseUrl, AuthType authType,
                              String headerName, String prefix, boolean enabled) {
        Provider provider = new Provider();
        provider.setCode(code);
        provider.setDisplayName(displayName);
        provider.setBaseUrl(baseUrl);
        provider.setAuthType(authType);
        provider.setAuthHeaderName(headerName);
        provider.setAuthPrefix(prefix);
        provider.setEnabled(enabled);
        provider.setCreatedAt(Instant.now().minus(Duration.ofDays(60)));
        return providerRepository.save(provider);
    }

    private Map<String, AiModel> seedModels(Map<String, Provider> providers) {
        List<ModelDef> definitions = List.of(
                new ModelDef("gpt-4.1", "GPT-4.1", "openai", "0.002000", "0.008000", 128000),
                new ModelDef("gpt-4o-mini", "GPT-4o mini", "openai", "0.000150", "0.000600", 128000),
                new ModelDef("claude-sonnet-4-5", "Claude Sonnet 4.5", "anthropic", "0.003000", "0.015000", 200000),
                new ModelDef("mock-fast-1", "Sandbox Fast", "mock", "0.000500", "0.001500", 32000),
                new ModelDef("mock-reason-1", "Sandbox Reason", "mock", "0.002000", "0.006000", 64000)
        );
        Map<String, AiModel> models = new LinkedHashMap<>();
        for (ModelDef definition : definitions) {
            AiModel model = new AiModel();
            model.setProvider(providers.get(definition.providerCode()));
            model.setName(definition.name());
            model.setDisplayName(definition.displayName());
            model.setInputCostPer1k(new BigDecimal(definition.inputCost()));
            model.setOutputCostPer1k(new BigDecimal(definition.outputCost()));
            model.setContextWindow(definition.contextWindow());
            model.setEnabled(true);
            model.setCreatedAt(Instant.now().minus(Duration.ofDays(60)));
            models.put(definition.name(), modelRepository.save(model));
        }
        return models;
    }

    private Map<String, VirtualToken> seedTokens(Map<String, AppUser> users) {
        Map<String, VirtualToken> tokens = new LinkedHashMap<>();
        tokens.put("prasad-dev", token(users.get("prasad"), "kv_live_prasadDevAssistant9f2c41aa",
                "Development assistant", "*", 60, "50.00", null, null, null, 40));
        tokens.put("prasad-ci", token(users.get("prasad"), "kv_live_prasadCipipeline4d1e77ab",
                "CI pipeline", "gpt-4.1,mock-fast-1", 20, "10.00", null,
                Instant.now().plus(Duration.ofDays(10)), null, 21));
        tokens.put("nikhil-research", token(users.get("nikhil"), "kv_live_nikhilResearchLab4b7d20ce",
                "Research lab", "*", 120, "200.00", null, null, null, 35));
        tokens.put("wei-review", token(users.get("wei"), "kv_live_weiCodeReviewBot11a8f3d2",
                "Code review bot", "mock-fast-1,mock-reason-1", 30, "25.00", null, null, null, 28));
        tokens.put("ana-eval", token(users.get("ana"), "kv_live_anaEvalHarness6c0b95e1",
                "Evaluation harness", "claude-sonnet-4-5,mock-fast-1", 90, "150.00",
                null, null, null, 33));
        tokens.put("ravi-ops", token(users.get("ravi"), "kv_live_raviOpsCopilot2d74e8b0",
                "Ops copilot", "*", 60, "40.00", "10.0.0.0/8,127.0.0.1", null, null, 26));
        tokens.put("sara-marketing", token(users.get("sara"), "kv_live_saraMarketing07c3a5f9",
                "Campaign copy", "*", 30, "10.00", null, null,
                "Employee offboarded - access revoked", 30));
        return tokens;
    }

    private VirtualToken token(AppUser user, String raw, String name, String allowedModels, int rate,
                               String budget, String ipAllowlist, Instant expiresAt, String revokedReason,
                               int ageDays) {
        VirtualToken token = new VirtualToken();
        token.setUser(user);
        token.setName(name);
        token.setTokenPrefix(TokenService.prefixOf(raw));
        token.setTokenHash(tokenService.hash(raw));
        token.setAllowedModels(allowedModels);
        token.setRateLimitPerMin(rate);
        token.setMonthlyBudgetUsd(new BigDecimal(budget));
        token.setIpAllowlist(ipAllowlist);
        token.setExpiresAt(expiresAt);
        token.setCreatedAt(Instant.now().minus(Duration.ofDays(ageDays)));
        if (revokedReason != null) {
            token.setRevokedAt(Instant.now().minus(Duration.ofDays(3)));
            token.setRevokedReason(revokedReason);
        }
        return tokenRepository.save(token);
    }

    private int seedRequestHistory(Map<String, AppUser> users, Map<String, VirtualToken> tokens,
                                   Map<String, Provider> providers, Map<String, AiModel> models) {
        Random random = new Random(42);
        String[] tokenKeys = {"prasad-dev", "prasad-dev", "prasad-dev", "prasad-dev", "nikhil-research",
                "nikhil-research", "nikhil-research", "ana-eval", "ana-eval", "wei-review", "wei-review",
                "ravi-ops", "prasad-ci", "sara-marketing"};
        String[] modelKeys = {"mock-fast-1", "mock-fast-1", "mock-fast-1", "mock-fast-1", "mock-fast-1",
                "mock-fast-1", "gpt-4.1", "gpt-4.1", "claude-sonnet-4-5", "mock-reason-1",
                "mock-reason-1", "gpt-4o-mini"};
        String[] clientIps = {"10.12.4.18", "10.12.4.22", "10.40.8.7", "10.40.8.11", "172.16.5.4",
                "10.12.9.31", "10.40.9.5"};

        List<Object[]> batch = new ArrayList<>();
        Map<String, Instant> lastUsed = new LinkedHashMap<>();
        Instant now = Instant.now();

        for (int i = 0; i < 2600; i++) {
            String tokenKey = tokenKeys[random.nextInt(tokenKeys.length)];
            VirtualToken token = tokens.get(tokenKey);
            AppUser user = token.getUser();
            String modelKey = modelKeys[random.nextInt(modelKeys.length)];
            AiModel model = models.get(modelKey);
            int ageDays = random.nextInt(30);
            int hour = weightedHour(random);
            Instant createdAt = LocalDate.now(ZoneOffset.UTC).minusDays(ageDays)
                    .atTime(LocalTime.of(hour, random.nextInt(60), random.nextInt(60)))
                    .toInstant(ZoneOffset.UTC);
            if (createdAt.isAfter(now)) {
                createdAt = now.minus(Duration.ofMinutes(random.nextInt(240) + 1));
            }
            String clientIp = clientIps[random.nextInt(clientIps.length)];

            int roll = random.nextInt(100);
            String decision;
            int status;
            String denialReason = null;
            int prompt = 0;
            int completion = 0;
            BigDecimal cost = BigDecimal.ZERO;
            int latency;

            boolean revokedAtThatTime = token.isRevoked() && createdAt.isAfter(token.getRevokedAt());

            if (revokedAtThatTime) {
                decision = "DENIED";
                status = 401;
                denialReason = "unauthorized: This virtual key has been revoked";
                latency = 4 + random.nextInt(24);
            } else if (roll < 86) {
                decision = "ALLOWED";
                status = 200;
                prompt = 350 + random.nextInt(2600);
                completion = 120 + random.nextInt(850);
                cost = cost(model, prompt, completion);
                latency = 420 + random.nextInt(3200);
            } else if (roll < 95) {
                decision = "DENIED";
                String reason;
                if (!token.allowsModel(model.getName())) {
                    reason = "model_not_allowed";
                    denialReason = "model_not_allowed: Model '" + model.getName()
                            + "' is not permitted for this virtual key";
                } else if (!token.ipList().isEmpty()
                        && token.ipList().stream().noneMatch(rule -> IpMatcher.matches(clientIp, rule))) {
                    reason = "ip_not_allowed";
                    denialReason = "ip_not_allowed: Request origin is not permitted for this virtual key";
                } else {
                    reason = "rate_limited";
                    denialReason = "rate_limited: Rate limit exceeded ("
                            + token.getRateLimitPerMin() + " requests/minute)";
                }
                status = switch (reason) {
                    case "rate_limited" -> 429;
                    default -> 403;
                };
                latency = 4 + random.nextInt(24);
            } else {
                decision = "UPSTREAM_ERROR";
                status = random.nextBoolean() ? 500 : 502;
                denialReason = "upstream_" + status;
                latency = 300 + random.nextInt(2800);
            }

            String endpoint = modelKey.startsWith("claude") ? "/gateway/v1/messages" : "/gateway/v1/chat/completions";
            batch.add(new Object[]{
                    UUID.randomUUID(),
                    "req_" + randomHex(random),
                    user.getId(),
                    token.getId(),
                    providers.get(model.getProvider().getCode()).getId(),
                    model.getName(),
                    endpoint,
                    "POST",
                    status,
                    prompt,
                    completion,
                    cost,
                    latency,
                    clientIp,
                    decision,
                    denialReason,
                    Timestamp.from(createdAt)
            });
            if ("ALLOWED".equals(decision)) {
                Instant previous = lastUsed.get(tokenKey);
                if (previous == null || createdAt.isAfter(previous)) {
                    lastUsed.put(tokenKey, createdAt);
                }
            }
        }

        jdbc.batchUpdate("""
                insert into request_logs (id, request_id, user_id, token_id, provider_id, model, endpoint,
                    method, status_code, prompt_tokens, completion_tokens, cost_usd, latency_ms, client_ip,
                    decision, denial_reason, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, batch);

        lastUsed.forEach((key, instant) -> jdbc.update(
                "update virtual_tokens set last_used_at = ? where id = ?",
                Timestamp.from(instant), tokens.get(key).getId()));
        return batch.size();
    }

    private int weightedHour(Random random) {
        int[] hours = {9, 10, 10, 11, 11, 12, 13, 14, 14, 15, 15, 16, 16, 17, 18, 20, 22, 3};
        return hours[random.nextInt(hours.length)];
    }

    private BigDecimal cost(AiModel model, int prompt, int completion) {
        BigDecimal thousand = BigDecimal.valueOf(1000);
        return model.getInputCostPer1k().multiply(BigDecimal.valueOf(prompt)).divide(thousand, 8, RoundingMode.HALF_UP)
                .add(model.getOutputCostPer1k().multiply(BigDecimal.valueOf(completion))
                        .divide(thousand, 8, RoundingMode.HALF_UP))
                .setScale(6, RoundingMode.HALF_UP);
    }

    private String randomHex(Random random) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            sb.append(Integer.toHexString(random.nextInt(16)));
        }
        return sb.toString();
    }

    private void seedAlerts(Map<String, AppUser> users, Map<String, VirtualToken> tokens) {
        VirtualToken token = tokens.get("prasad-dev");
        AnomalyAlert burst = new AnomalyAlert();
        burst.setTokenId(token.getId());
        burst.setUserId(users.get("prasad").getId());
        burst.setAlertType("REQUEST_BURST");
        burst.setSeverity(AlertSeverity.HIGH);
        burst.setMessage("Virtual key 'Development assistant' (" + token.getTokenPrefix()
                + ") issued 312 requests in 15 minutes against a 7-day baseline of 11.");
        burst.setObservedValue(new BigDecimal("312"));
        burst.setBaselineValue(new BigDecimal("11.00"));
        burst.setStatus(AlertStatus.OPEN);
        burst.setCreatedAt(Instant.now().minus(Duration.ofHours(2)));
        alertRepository.save(burst);

        VirtualToken research = tokens.get("nikhil-research");
        AnomalyAlert spend = new AnomalyAlert();
        spend.setTokenId(research.getId());
        spend.setUserId(users.get("nikhil").getId());
        spend.setAlertType("SPEND_SPIKE");
        spend.setSeverity(AlertSeverity.MEDIUM);
        spend.setMessage("Daily spend for 'Research lab' is 3.1x the trailing daily average.");
        spend.setObservedValue(new BigDecimal("41.20"));
        spend.setBaselineValue(new BigDecimal("13.10"));
        spend.setStatus(AlertStatus.OPEN);
        spend.setCreatedAt(Instant.now().minus(Duration.ofHours(9)));
        alertRepository.save(spend);

        AnomalyAlert resolved = new AnomalyAlert();
        resolved.setTokenId(tokens.get("sara-marketing").getId());
        resolved.setUserId(users.get("sara").getId());
        resolved.setAlertType("TOKEN_AFTER_OFFBOARDING");
        resolved.setSeverity(AlertSeverity.HIGH);
        resolved.setMessage("Revoked key continued to be used after employee offboarding. Requests were rejected.");
        resolved.setObservedValue(new BigDecimal("4"));
        resolved.setBaselineValue(BigDecimal.ZERO);
        resolved.setStatus(AlertStatus.RESOLVED);
        resolved.setCreatedAt(Instant.now().minus(Duration.ofDays(3)));
        resolved.setAcknowledgedAt(Instant.now().minus(Duration.ofDays(3)).plus(Duration.ofMinutes(20)));
        resolved.setResolvedAt(Instant.now().minus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
        alertRepository.save(resolved);
    }

    private void seedAuditTrail(Map<String, AppUser> users, Map<String, VirtualToken> tokens) {
        AppUser admin = users.get("admin");
        auditService.record(admin.getId(), admin.getEmail(), "EMPLOYEE_CREATED", "USER",
                users.get("prasad").getId().toString(), "employeeCode=EMP001, department=ENG", "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "EMPLOYEE_CREATED", "USER",
                users.get("nikhil").getId().toString(), "employeeCode=EMP002, department=AIR", "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "TOKEN_CREATED", "VIRTUAL_TOKEN",
                tokens.get("prasad-dev").getId().toString(),
                "name=Development assistant, prefix=" + tokens.get("prasad-dev").getTokenPrefix(), "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "TOKEN_CREATED", "VIRTUAL_TOKEN",
                tokens.get("nikhil-research").getId().toString(),
                "name=Research lab, prefix=" + tokens.get("nikhil-research").getTokenPrefix(), "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "CREDENTIAL_ADDED", "PROVIDER",
                "MockAI sandbox credential registered (fingerprint only)", "keyVersion=1", "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "EMPLOYEE_STATUS_CHANGED", "USER",
                users.get("sara").getId().toString(),
                "status=OFFBOARDED, revokedKeys=1, reason=Employment ended", "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "TOKEN_REVOKED", "VIRTUAL_TOKEN",
                tokens.get("sara-marketing").getId().toString(),
                "prefix=" + tokens.get("sara-marketing").getTokenPrefix() + ", reason=Employee offboarded",
                "10.12.0.4");
        auditService.record(admin.getId(), admin.getEmail(), "DEPARTMENT_BUDGET_UPDATED", "DEPARTMENT",
                users.get("nikhil").getDepartment().getId().toString(), "from=3500.00, to=4000.00", "10.12.0.4");
    }

    public record ModelDef(String name, String displayName, String providerCode, String inputCost,
                           String outputCost, int contextWindow) {
    }
}
