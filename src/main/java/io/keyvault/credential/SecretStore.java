package io.keyvault.credential;

/**
 * Abstraction over the secret backend. The bundled implementation encrypts credentials
 * in the application database; a HashiCorp Vault transit implementation can be plugged in
 * without touching the gateway.
 */
public interface SecretStore {

    SealedSecret seal(String plaintext);

    String open(String ciphertext, int keyVersion);

    String backend();

    record SealedSecret(String ciphertext, int keyVersion, String lastFour) {
    }
}
