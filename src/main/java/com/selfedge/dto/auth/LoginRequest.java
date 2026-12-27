package com.selfedge.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "Email address is required.")
        @Size(max = 255, message = "Email address must not exceed 255 characters.")
        @Pattern(regexp = "^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$", message = "Please enter a valid email address.")
        String email,

        @NotBlank(message = "Password is required.")
        @Size(max = 72, message = "Password must not exceed 72 characters.")
        String password,

        Boolean rememberMe
) {
    public LoginRequest {
        email = email != null ? email.trim() : null;
        rememberMe = rememberMe != null ? rememberMe : Boolean.FALSE;
    }

    @Override
    public String toString() {
        return "LoginRequest[email=" + email
                + ", password=[PROTECTED]"
                + ", rememberMe=" + rememberMe + "]";
    }
}
