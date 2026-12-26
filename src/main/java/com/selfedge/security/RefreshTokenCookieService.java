package com.selfedge.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;

@Service
public class RefreshTokenCookieService {

    private final String cookieName;
    private final String cookiePath;
    private final boolean cookieSecure;
    private final String cookieSameSite;
    private final String cookieDomain;

    public RefreshTokenCookieService(
            @Value("${app.security.cookie.name:selfedge_refresh_token}") String cookieName,
            @Value("${app.security.cookie.path:/api/v1/auth}") String cookiePath,
            @Value("${app.security.cookie.secure:true}") boolean cookieSecure,
            @Value("${app.security.cookie.same-site:Lax}") String cookieSameSite,
            @Value("${app.security.cookie.domain:}") String cookieDomain
    ) {
        this.cookieName = cookieName;
        this.cookiePath = cookiePath;
        this.cookieSecure = cookieSecure;
        this.cookieSameSite = cookieSameSite;
        this.cookieDomain = cookieDomain != null ? cookieDomain.trim() : "";
    }

    public ResponseCookie createRefreshCookie(String rawToken, boolean rememberMe, Duration persistentMaxAge) {
        ResponseCookie.ResponseCookieBuilder builder = baseCookieBuilder(rawToken);
        if (rememberMe && persistentMaxAge != null) {
            builder.maxAge(persistentMaxAge);
        }
        return builder.build();
    }

    public ResponseCookie clearRefreshCookie() {
        return baseCookieBuilder("")
                .maxAge(Duration.ZERO)
                .build();
    }

    public Optional<String> extractRefreshToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null || cookies.length == 0) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    public String getCookieName() {
        return cookieName;
    }

    private ResponseCookie.ResponseCookieBuilder baseCookieBuilder(String value) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(cookieName, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(cookieSameSite)
                .path(cookiePath);
        if (!cookieDomain.isEmpty()) {
            builder.domain(cookieDomain);
        }
        return builder;
    }
}
