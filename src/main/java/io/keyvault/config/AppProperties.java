package io.keyvault.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties(prefix = "keyvault")
public class AppProperties {

    /** Base64 encoded 32-byte AES key used to wrap provider credentials. */
    private String masterKey;
    /** Server-side pepper mixed into virtual token hashes. */
    private String tokenPepper;
    /** Environment segment embedded in generated tokens (live, test, dev). */
    private String environment = "live";

    private final Gateway gateway = new Gateway();
    private final Policy policy = new Policy();
    private final Demo demo = new Demo();
    private final MockProvider mockProvider = new MockProvider();

    @Getter
    @Setter
    public static class Gateway {
        private long maxBodyBytes = 2 * 1024 * 1024;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(90);
        private boolean trustProxyHeaders = false;
    }

    @Getter
    @Setter
    public static class Policy {
        private int defaultRateLimitPerMinute = 60;
        private boolean allowRemoteTokenCreation = true;
        private int maxActiveTokensPerUser = 5;
    }

    @Getter
    @Setter
    public static class Demo {
        private boolean seed = false;
    }

    @Getter
    @Setter
    public static class MockProvider {
        private boolean enabled = false;
    }
}
