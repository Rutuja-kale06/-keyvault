package io.keyvault.credential;

import io.keyvault.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CryptoServiceTest {

    private CryptoService cryptoService;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties();
        properties.setMasterKey(Base64.getEncoder()
                .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        cryptoService = new CryptoService(properties, new MockEnvironment());
    }

    @Test
    void sealsAndOpensProviderSecrets() {
        CryptoService.SealedSecret sealed = cryptoService.seal("sk-live-super-secret-value");

        assertEquals(1, sealed.keyVersion());
        assertEquals("alue", sealed.lastFour());
        assertTrue(sealed.ciphertext().startsWith("v1:"));
        assertEquals("sk-live-super-secret-value", cryptoService.open(sealed.ciphertext()));
    }

    @Test
    void usesFreshIvForEverySeal() {
        CryptoService.SealedSecret first = cryptoService.seal("same-plaintext");
        CryptoService.SealedSecret second = cryptoService.seal("same-plaintext");

        assertNotEquals(first.ciphertext(), second.ciphertext());
        assertEquals(cryptoService.open(first.ciphertext()), cryptoService.open(second.ciphertext()));
    }

    @Test
    void rejectsTamperedCiphertext() {
        CryptoService.SealedSecret sealed = cryptoService.seal("sk-tamper-test");
        String blob = sealed.ciphertext();
        int index = blob.length() - 6;
        char replacement = blob.charAt(index) == 'A' ? 'B' : 'A';
        String tampered = blob.substring(0, index) + replacement + blob.substring(index + 1);

        assertThrows(IllegalStateException.class, () -> cryptoService.open(tampered));
    }

    @Test
    void rejectsUnknownKeyVersion() {
        assertThrows(IllegalStateException.class, () -> cryptoService.open("v9:AAAA"));
    }

    @Test
    void refusesWrongKeyLength() {
        AppProperties properties = new AppProperties();
        properties.setMasterKey(Base64.getEncoder().encodeToString("too-short".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalStateException.class, () -> new CryptoService(properties, new MockEnvironment()));
    }

    @Test
    void fingerprintsAreStableAndShort() {
        String fingerprint = CryptoService.fingerprint("sk-test-secret");
        assertEquals(8, fingerprint.length());
        assertEquals(fingerprint, CryptoService.fingerprint("sk-test-secret"));
        assertNotEquals(fingerprint, CryptoService.fingerprint("sk-test-secret-2"));
    }
}
