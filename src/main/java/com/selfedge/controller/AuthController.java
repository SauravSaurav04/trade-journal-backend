package com.selfedge.controller;

import com.selfedge.dto.auth.AuthResponse;
import com.selfedge.dto.auth.ChangePasswordRequest;
import com.selfedge.dto.auth.LoginRequest;
import com.selfedge.dto.auth.RegisterRequest;
import com.selfedge.dto.auth.UserResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.security.RefreshTokenCookieService;
import com.selfedge.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookieService cookieService;

    public AuthController(AuthService authService, RefreshTokenCookieService cookieService) {
        this.authService = authService;
        this.cookieService = cookieService;
    }

    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        AuthService.RegistrationResult result = authService.register(request);
        AuthService.IssuedRefreshToken refreshToken = result.refreshToken();
        ResponseCookie cookie = cookieService.createRefreshCookie(
                refreshToken.rawToken(),
                refreshToken.rememberMe(),
                refreshToken.lifetime()
        );

        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(result.user());
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientKey = httpRequest.getRemoteAddr();
        AuthService.AuthSessionResult result = authService.login(request, clientKey);
        AuthService.IssuedRefreshToken refreshToken = result.refreshToken();
        ResponseCookie cookie = cookieService.createRefreshCookie(
                refreshToken.rawToken(),
                refreshToken.rememberMe(),
                refreshToken.lifetime()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(result.response());
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest httpRequest) {
        String rawRefreshToken = cookieService.extractRefreshToken(httpRequest).orElse(null);
        AuthService.AuthSessionResult result = authService.refresh(rawRefreshToken);
        AuthService.IssuedRefreshToken refreshToken = result.refreshToken();
        ResponseCookie cookie = cookieService.createRefreshCookie(
                refreshToken.rawToken(),
                refreshToken.rememberMe(),
                refreshToken.lifetime()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(result.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest) {
        String rawRefreshToken = cookieService.extractRefreshToken(httpRequest).orElse(null);
        authService.logout(rawRefreshToken);
        ResponseCookie clearedCookie = cookieService.clearRefreshCookie();

        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearedCookie.toString())
                .build();
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody ChangePasswordRequest request
    ) {
        authService.changePassword(principal.userId(), request);
        ResponseCookie clearedCookie = cookieService.clearRefreshCookie();

        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearedCookie.toString())
                .build();
    }
}
