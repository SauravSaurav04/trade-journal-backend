package com.selfedge.dto.auth;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "First name is required.")
        @Size(max = 100, message = "First name must not exceed 100 characters.")
        String firstName,

        @NotBlank(message = "Last name is required.")
        @Size(max = 100, message = "Last name must not exceed 100 characters.")
        String lastName,

        @NotBlank(message = "Email address is required.")
        @Size(max = 255, message = "Email address must not exceed 255 characters.")
        @Pattern(regexp = "^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$", message = "Please enter a valid email address.")
        String email,

        @NotBlank(message = "Password is required.")
        @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters.")
        String password,

        @NotNull(message = "You must agree to the Terms of Service and Privacy Policy.")
        @AssertTrue(message = "You must agree to the Terms of Service and Privacy Policy.")
        Boolean acceptedTerms
) {
    public RegisterRequest {
        firstName = firstName != null ? firstName.trim() : null;
        lastName = lastName != null ? lastName.trim() : null;
        email = email != null ? email.trim() : null;
    }

    @Override
    public String toString() {
        return "RegisterRequest[firstName=" + firstName
                + ", lastName=" + lastName
                + ", email=" + email
                + ", password=[PROTECTED]"
                + ", acceptedTerms=" + acceptedTerms + "]";
    }
}
