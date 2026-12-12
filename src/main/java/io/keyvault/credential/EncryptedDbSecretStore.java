package io.keyvault.credential;

import org.springframework.stereotype.Component;

@Component
public class EncryptedDbSecretStore implements SecretStore {

    private final CryptoService cryptoService;

    public EncryptedDbSecretStore(CryptoService cryptoService) {
        this.cryptoService = cryptoService;
    }

    @Override
    public SealedSecret seal(String plaintext) {
        CryptoService.SealedSecret sealed = cryptoService.seal(plaintext);
        return new SealedSecret(sealed.ciphertext(), sealed.keyVersion(), sealed.lastFour());
    }

    @Override
    public String open(String ciphertext, int keyVersion) {
        return cryptoService.open(ciphertext);
    }

    @Override
    public String backend() {
        return "aes-256-gcm/local-db";
    }
}
