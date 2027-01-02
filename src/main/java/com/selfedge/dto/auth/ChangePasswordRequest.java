package com.selfedge.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Password-change payload for {@code POST /api/v1/auth/change-password}.
 * Matches the registration password policy (8-72 characters for BCrypt compatibility).
 */
public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required.")
        String currentPassword,

        @NotBlank(message = "New password is required.")
        @Size(min = 8, max = 72, message = "New password must be between 8 and 72 characters.")
        String newPassword
) {
    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword=[PROTECTED], newPassword=[PROTECTED]]";
    }
}
