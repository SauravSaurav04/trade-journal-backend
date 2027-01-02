package com.selfedge.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Update payload for {@code PUT /api/v1/users/me}.
 * Only allows updating personal identity fields (first and last name).
 */
public record UpdateUserProfileRequest(
        @NotBlank(message = "First name is required.")
        @Size(max = 100, message = "First name must not exceed 100 characters.")
        String firstName,

        @NotBlank(message = "Last name is required.")
        @Size(max = 100, message = "Last name must not exceed 100 characters.")
        String lastName
) {
    public UpdateUserProfileRequest {
        firstName = firstName != null ? firstName.trim() : null;
        lastName = lastName != null ? lastName.trim() : null;
    }
}
