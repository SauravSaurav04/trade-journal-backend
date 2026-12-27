package com.selfedge.dto.auth;

public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        UserResponse user
) {
    public static final String BEARER_TOKEN_TYPE = "Bearer";

    public static AuthResponse bearer(String accessToken, long expiresIn, UserResponse user) {
        return new AuthResponse(accessToken, BEARER_TOKEN_TYPE, expiresIn, user);
    }
}
