package io.keyvault.identity;

public enum UserStatus {
    ACTIVE,
    SUSPENDED,
    OFFBOARDED;

    public boolean canAuthenticate() {
        return this == ACTIVE;
    }
}
