package io.keyvault.auth;

import io.keyvault.identity.AppUser;

import java.util.UUID;

public record SessionUser(
        UUID id,
        String employeeCode,
        String fullName,
        String email,
        String role,
        String department,
        String status
) {
    public static SessionUser from(AppUser user) {
        return new SessionUser(
                user.getId(),
                user.getEmployeeCode(),
                user.getFullName(),
                user.getEmail(),
                user.getRole().name(),
                user.departmentName(),
                user.getStatus().name()
        );
    }
}
