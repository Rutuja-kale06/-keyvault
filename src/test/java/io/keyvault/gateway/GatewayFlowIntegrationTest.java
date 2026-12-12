package io.keyvault.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.keyvault.credential.SecretStore;
import io.keyvault.identity.AppUser;
import io.keyvault.identity.AppUserRepository;
import io.keyvault.identity.Department;
import io.keyvault.identity.DepartmentRepository;
import io.keyvault.identity.Role;
import io.keyvault.identity.UserStatus;
import io.keyvault.provider.AiModel;
import io.keyvault.provider.AiModelRepository;
import io.keyvault.provider.AuthType;
import io.keyvault.provider.Provider;
import io.keyvault.provider.ProviderCredential;
import io.keyvault.provider.ProviderCredentialRepository;
import io.keyvault.provider.ProviderRepository;
import io.keyvault.token.IssuedToken;
import io.keyvault.token.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end coverage of the gateway pipeline against the bundled mock provider:
 * opaque-token authentication, policy evaluation, credential injection, upstream proxying,
 * usage accounting, revocation, model scoping and rate limiting.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:keyvault-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "keyvault.master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                "keyvault.token-pepper=integration-test-pepper",
                "keyvault.demo.seed=false",
                "keyvault.mock-provider.enabled=true",
                "keyvault.policy.max-active-tokens-per-user=50"
        })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GatewayFlowIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DepartmentRepository departmentRepository;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private ProviderRepository providerRepository;

    @Autowired
    private ProviderCredentialRepository credentialRepository;

    @Autowired
    private AiModelRepository modelRepository;

    @Autowired
    private SecretStore secretStore;

    @Autowired
    private TokenService tokenService;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final AtomicInteger sequence = new AtomicInteger();

    private AppUser employee;
    private boolean seeded;

    @BeforeEach
    void setUpCatalog() {
        if (seeded) {
            return;
        }
        Department department = departmentRepository.save(new Department(
                "IT", "Integration Tests", new BigDecimal("5000.00")));

        Provider provider = new Provider();
        provider.setCode("mock");
        provider.setDisplayName("Mock Provider");
        provider.setBaseUrl("http://127.0.0.1:" + port + "/mock");
        provider.setAuthType(AuthType.BEARER);
        provider.setAuthPrefix("Bearer");
        provider.setEnabled(true);
        providerRepository.save(provider);

        SecretStore.SealedSecret sealed = secretStore.seal("sk-it-mock-secret-1234");
        ProviderCredential credential = new ProviderCredential();
        credential.setProvider(provider);
        credential.setLabel("integration");
        credential.setCiphertext(sealed.ciphertext());
        credential.setKeyVersion(sealed.keyVersion());
        credential.setLastFour(sealed.lastFour());
        credential.setActive(true);
        credentialRepository.save(credential);

        AiModel model = new AiModel();
        model.setProvider(provider);
        model.setName("mock-fast-1");
        model.setDisplayName("Mock Fast");
        model.setInputCostPer1k(new BigDecimal("0.010000"));
        model.setOutputCostPer1k(new BigDecimal("0.020000"));
        model.setContextWindow(8192);
        model.setEnabled(true);
        modelRepository.save(model);

        employee = new AppUser();
        employee.setEmployeeCode("IT-EMP-001");
        employee.setEmail("integration.employee@keyvault.test");
        employee.setFullName("Integration Employee");
        employee.setDepartment(department);
        employee.setRole(Role.EMPLOYEE);
        employee.setStatus(UserStatus.ACTIVE);
        employee.setPasswordHash("not-used-in-this-test");
        userRepository.save(employee);

        seeded = true;
    }

    @Test
    void routesAllowedRequestAndRecordsUsage() throws Exception {
        IssuedToken issued = createToken("mock-fast-1", 60);

        HttpResponse<String> response = call(issued.rawToken(), "mock-fast-1");

        assertEquals(200, response.statusCode());
        String requestId = response.headers().firstValue("X-KeyVault-Request-Id").orElse(null);
        assertNotNull(requestId);
        assertTrue(response.body().contains("KeyVault sandbox response"));

        Map<String, Object> row = jdbc.queryForMap(
                "select decision, prompt_tokens, completion_tokens, cost_usd, model "
                        + "from request_logs where request_id = ?", requestId);
        assertEquals("ALLOWED", row.get("decision").toString());
        assertEquals("mock-fast-1", row.get("model").toString());
        assertTrue(((Number) row.get("prompt_tokens")).intValue() > 0);
        assertTrue(((Number) row.get("completion_tokens")).intValue() > 0);
        assertTrue(((BigDecimal) row.get("cost_usd")).signum() > 0);

        assertEquals("59", response.headers().firstValue("X-RateLimit-Remaining").orElse(null));
    }

    @Test
    void rejectsModelOutsideTokenScope() throws Exception {
        IssuedToken issued = createToken("mock-reason-1", 60);

        HttpResponse<String> response = call(issued.rawToken(), "mock-fast-1");

        assertEquals(403, response.statusCode());
        assertTrue(response.body().contains("model_not_allowed"));
    }

    @Test
    void rejectsRevokedTokenImmediately() throws Exception {
        IssuedToken issued = createToken("mock-fast-1", 60);
        assertEquals(200, call(issued.rawToken(), "mock-fast-1").statusCode());

        tokenService.revoke(issued.token(), "integration test", employee);

        HttpResponse<String> response = call(issued.rawToken(), "mock-fast-1");
        assertEquals(401, response.statusCode());
        assertTrue(response.body().contains("revoked"));
    }

    @Test
    void enforcesPerTokenRateLimit() throws Exception {
        IssuedToken issued = createToken("mock-fast-1", 1);

        assertEquals(200, call(issued.rawToken(), "mock-fast-1").statusCode());

        HttpResponse<String> denied = call(issued.rawToken(), "mock-fast-1");
        assertEquals(429, denied.statusCode());
        assertTrue(denied.body().contains("rate_limited"));
    }

    @Test
    void rejectsUnknownAndMissingTokens() throws Exception {
        assertEquals(401, call("kv_live_notARealToken1234567890", "mock-fast-1").statusCode());
        assertEquals(401, call(null, "mock-fast-1").statusCode());
    }

    @Test
    void listsModelsVisibleToTheToken() throws Exception {
        IssuedToken issued = createToken("*", 60);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/gateway/v1/models"))
                .header("Authorization", "Bearer " + issued.rawToken())
                .GET()
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("mock-fast-1"));
    }

    private IssuedToken createToken(String allowedModels, int rateLimit) {
        return tokenService.create(employee, "IT key " + sequence.incrementAndGet(), allowedModels,
                rateLimit, new BigDecimal("100.00"), null, null);
    }

    private HttpResponse<String> call(String token, String model) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/gateway/v1/chat/completions"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(Map.of(
                        "model", model,
                        "messages", List.of(Map.of("role", "user",
                                "content", "Explain identity-aware access."))))));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }
}
