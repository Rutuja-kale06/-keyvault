package io.keyvault.credential;

import io.keyvault.common.ApiException;
import io.keyvault.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Envelope encryption for provider credentials.
 *
 * <p>Format: {@code v<keyVersion>:<base64(iv || ciphertext || tag)>} using AES-256-GCM.
 * The data-encryption key is derived from {@code keyvault.master-key}; in production this
 * key should itself be wrapped by a KMS (or delegated to HashiCorp Vault transit).</p>
 */
@Service
public class CryptoService {

    private static final Logger log = LoggerFactory.getLogger(CryptoService.class);
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int ACTIVE_KEY_VERSION = 1;
    private static final String DEV_MASTER_KEY = "dev-only-master-key-32-bytes-ok!";

    private final Map<Integer, SecretKeySpec> keys = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final int activeVersion;

    public CryptoService(AppProperties properties, Environment environment) {
        String configured = properties.getMasterKey();
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException("keyvault.master-key must be configured");
        }
        byte[] material;
        try {
            material = Base64.getDecoder().decode(configured.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("keyvault.master-key must be valid base64", ex);
        }
        if (material.length != 32) {
            throw new IllegalStateException("keyvault.master-key must decode to exactly 32 bytes, got " + material.length);
        }
        String plain = new String(material, StandardCharsets.UTF_8);
        boolean prod = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (prod && DEV_MASTER_KEY.equals(plain)) {
            throw new IllegalStateException("Refusing to start with the development master key in the prod profile");
        }
        this.keys.put(ACTIVE_KEY_VERSION, new SecretKeySpec(material, "AES"));
        this.activeVersion = ACTIVE_KEY_VERSION;
        if (DEV_MASTER_KEY.equals(plain)) {
            log.warn("Using the development credential-encryption key. Set KEYVAULT_MASTER_KEY before deploying.");
        }
    }

    public SealedSecret seal(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw ApiException.badRequest("invalid_secret", "Secret must not be empty");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeVersion), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            String blob = "v" + activeVersion + ":" + Base64.getEncoder().encodeToString(payload);
            String lastFour = plaintext.length() <= 4 ? "****" : plaintext.substring(plaintext.length() - 4);
            return new SealedSecret(blob, activeVersion, lastFour);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to encrypt credential", ex);
        }
    }

    public String open(String blob) {
        if (blob == null || blob.isBlank() || !blob.contains(":")) {
            throw new IllegalStateException("Malformed ciphertext");
        }
        try {
            String[] parts = blob.split(":", 2);
            int version = Integer.parseInt(parts[0].substring(1));
            SecretKeySpec key = keys.get(version);
            if (key == null) {
                throw new IllegalStateException("Unknown credential key version " + version);
            }
            byte[] payload = Base64.getDecoder().decode(parts[1]);
            if (payload.length <= IV_LENGTH) {
                throw new IllegalStateException("Malformed ciphertext payload");
            }
            byte[] iv = Arrays.copyOfRange(payload, 0, IV_LENGTH);
            byte[] ciphertext = Arrays.copyOfRange(payload, IV_LENGTH, payload.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to decrypt credential", ex);
        }
    }

    public int activeKeyVersion() {
        return activeVersion;
    }

    /** Short fingerprint of a secret for display and audit without revealing it. */
    public static String fingerprint(String secret) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record SealedSecret(String ciphertext, int keyVersion, String lastFour) {
    }
}
