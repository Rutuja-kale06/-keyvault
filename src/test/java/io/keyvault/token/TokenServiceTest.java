package io.keyvault.token;

import io.keyvault.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenServiceTest {

    private TokenService tokenService;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties();
        properties.setEnvironment("live");
        properties.setTokenPepper("unit-test-pepper");
        tokenService = new TokenService(null, properties, null);
    }

    @Test
    void generatesOpaqueEnvironmentScopedTokens() {
        String raw = tokenService.generateRawToken();

        assertTrue(raw.startsWith("kv_live_"));
        assertTrue(raw.length() > 30);
        assertNotEquals(raw, tokenService.generateRawToken());
        assertEquals(raw.substring(0, 16), TokenService.prefixOf(raw));
    }

    @Test
    void hashesAreDeterministicAndPeppered() {
        String raw = "kv_live_demoTokenForHashing123";
        String hash = tokenService.hash(raw);

        assertEquals(64, hash.length());
        assertEquals(hash, tokenService.hash(raw));

        AppProperties otherPepper = new AppProperties();
        otherPepper.setTokenPepper("different-pepper");
        otherPepper.setEnvironment("live");
        assertNotEquals(hash, new TokenService(null, otherPepper, null).hash(raw));
    }

    @Test
    void sha256ProducesStableHexDigest() {
        String digest = TokenService.sha256("keyvault");
        assertEquals(64, digest.length());
        assertEquals(digest, TokenService.sha256("keyvault"));
        assertEquals(TokenService.sha256("keyvault"), TokenService.sha256("keyvault"));
        assertNotEquals(digest, TokenService.sha256("keyvault2"));
    }

    @Test
    void virtualTokenScopesAndExpiryBehave() {
        VirtualToken token = new VirtualToken();
        token.setAllowedModels("gpt-4.1, mock-fast-1");

        assertTrue(token.allowsModel("gpt-4.1"));
        assertTrue(token.allowsModel("mock-fast-1"));
        assertFalse(token.allowsModel("claude-sonnet-4-5"));

        token.setAllowedModels(VirtualToken.ALL_MODELS);
        assertTrue(token.allowsModel("anything"));

        token.setExpiresAt(java.time.Instant.now().plusSeconds(60));
        assertFalse(token.isExpired());
        token.setExpiresAt(java.time.Instant.now().minusSeconds(60));
        assertTrue(token.isExpired());

        token.setRevokedAt(java.time.Instant.now());
        assertTrue(token.isRevoked());
    }
}
