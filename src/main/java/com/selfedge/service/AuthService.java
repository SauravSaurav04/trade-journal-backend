package com.selfedge.service;

import com.selfedge.dto.auth.AuthResponse;
import com.selfedge.dto.auth.ChangePasswordRequest;
import com.selfedge.dto.auth.LoginRequest;
import com.selfedge.dto.auth.RegisterRequest;
import com.selfedge.dto.auth.UpdateUserProfileRequest;
import com.selfedge.dto.auth.UserResponse;
import com.selfedge.entity.RefreshToken;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.exception.EmailAlreadyExistsException;
import com.selfedge.exception.InvalidCredentialsException;
import com.selfedge.exception.InvalidRefreshTokenException;
import com.selfedge.exception.InvalidRequestParameterException;
import com.selfedge.repository.RefreshTokenRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.security.JwtService;
import com.selfedge.security.LoginRateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int REFRESH_TOKEN_BYTES = 32;
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX_FORMAT = HexFormat.of();

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final LoginRateLimiter loginRateLimiter;
    private final String termsVersion;
    private final Duration sessionRefreshDuration;
    private final Duration rememberMeRefreshDuration;
    private final SecureRandom secureRandom = new SecureRandom();
    private final String dummyPasswordHash;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            LoginRateLimiter loginRateLimiter,
            @Value("${app.auth.terms-version:1.0}") String termsVersion,
            @Value("${app.security.refresh-token.session-expiration-hours:24}") long sessionExpirationHours,
            @Value("${app.security.refresh-token.remember-me-expiration-days:30}") long rememberMeExpirationDays
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.loginRateLimiter = loginRateLimiter;
        this.termsVersion = termsVersion;
        this.sessionRefreshDuration = Duration.ofHours(sessionExpirationHours);
        this.rememberMeRefreshDuration = Duration.ofDays(rememberMeExpirationDays);
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public RegistrationResult register(RegisterRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new EmailAlreadyExistsException();
        }

        String passwordHash = passwordEncoder.encode(request.password());
        User user = new User(
                request.firstName(),
                request.lastName(),
                normalizedEmail,
                passwordHash,
                UserRole.USER,
                Instant.now(),
                termsVersion
        );

        try {
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            throw new EmailAlreadyExistsException();
        }

        IssuedRefreshToken refreshToken = issueRefreshToken(user, false);
        return new RegistrationResult(UserResponse.from(user), refreshToken);
    }

    @Transactional
    public AuthSessionResult login(LoginRequest request, String clientKey) {
        loginRateLimiter.checkAllowed(clientKey);

        String normalizedEmail = User.normalizeEmail(request.email());
        Optional<User> optionalUser = userRepository.findByEmail(normalizedEmail);

        if (optionalUser.isEmpty()) {
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            loginRateLimiter.recordFailure(clientKey);
            throw new InvalidCredentialsException();
        }

        User user = optionalUser.get();
        boolean passwordMatches = passwordEncoder.matches(request.password(), user.getPasswordHash());
        if (!passwordMatches || !user.isEnabled()) {
            loginRateLimiter.recordFailure(clientKey);
            throw new InvalidCredentialsException();
        }

        loginRateLimiter.reset(clientKey);

        boolean rememberMe = Boolean.TRUE.equals(request.rememberMe());
        IssuedRefreshToken refreshToken = issueRefreshToken(user, rememberMe);
        AuthResponse authResponse = buildAuthResponse(user);
        return new AuthSessionResult(authResponse, refreshToken);
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthSessionResult refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }

        String tokenHash = hashToken(rawRefreshToken);
        RefreshToken existingToken = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(InvalidRefreshTokenException::new);

        Instant now = Instant.now();
        User user = existingToken.getUser();

        if (existingToken.isRevoked()) {
            int revokedCount = refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
            log.warn("Refresh token reuse detected for userId={}; revoked {} active session(s).",
                    user.getId(), revokedCount);
            throw new InvalidRefreshTokenException();
        }

        if (existingToken.isExpired(now)) {
            existingToken.revoke(now, null);
            refreshTokenRepository.save(existingToken);
            throw new InvalidRefreshTokenException();
        }

        if (!user.isEnabled()) {
            refreshTokenRepository.revokeAllActiveByUserId(user.getId(), now);
            throw new InvalidRefreshTokenException();
        }

        IssuedRefreshToken rotatedToken = issueRefreshToken(user, existingToken.isRememberMe());
        existingToken.revoke(now, rotatedToken.tokenId());
        refreshTokenRepository.save(existingToken);

        AuthResponse authResponse = buildAuthResponse(user);
        return new AuthSessionResult(authResponse, rotatedToken);
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String tokenHash = hashToken(rawRefreshToken);
        refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(token -> {
            if (!token.isRevoked()) {
                token.revoke(Instant.now(), null);
                refreshTokenRepository.save(token);
            }
        });
    }

    @Transactional(readOnly = true)
    public UserResponse getCurrentUser(UUID userId) {
        User user = userRepository.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(InvalidCredentialsException::new);
        return UserResponse.from(user);
    }

    @Transactional
    public UserResponse updateCurrentUserProfile(UUID userId, UpdateUserProfileRequest request) {
        User user = userRepository.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(InvalidCredentialsException::new);
        user.updateProfile(request.firstName(), request.lastName());
        User saved = userRepository.saveAndFlush(user);
        return UserResponse.from(saved);
    }

    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request) {
        User user = userRepository.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(InvalidCredentialsException::new);

        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new InvalidRequestParameterException("Current password is incorrect.");
        }

        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new InvalidRequestParameterException(
                    "New password must be different from your current password."
            );
        }

        user.changePassword(passwordEncoder.encode(request.newPassword()));
        userRepository.saveAndFlush(user);

        // Revoke all active refresh tokens so sessions authenticated with the old password cannot continue.
        int revokedCount = refreshTokenRepository.revokeAllActiveByUserId(user.getId(), Instant.now());
        log.info("Password changed for userId={}; revoked {} active refresh session(s).",
                user.getId(), revokedCount);
    }

    private AuthResponse buildAuthResponse(User user) {
        String accessToken = jwtService.generateAccessToken(user);
        return AuthResponse.bearer(
                accessToken,
                jwtService.getAccessTokenExpirationSeconds(),
                UserResponse.from(user)
        );
    }

    private IssuedRefreshToken issueRefreshToken(User user, boolean rememberMe) {
        byte[] randomBytes = new byte[REFRESH_TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);
        String rawToken = BASE64_URL_ENCODER.encodeToString(randomBytes);
        String tokenHash = hashToken(rawToken);

        Duration lifetime = rememberMe ? rememberMeRefreshDuration : sessionRefreshDuration;
        Instant expiresAt = Instant.now().plus(lifetime);

        RefreshToken entity = new RefreshToken(user, tokenHash, rememberMe, expiresAt);
        entity = refreshTokenRepository.save(entity);

        return new IssuedRefreshToken(entity.getId(), rawToken, rememberMe, lifetime);
    }

    static String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HEX_FORMAT.formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is not available.", ex);
        }
    }

    public record IssuedRefreshToken(UUID tokenId, String rawToken, boolean rememberMe, Duration lifetime) {
    }

    public record RegistrationResult(UserResponse user, IssuedRefreshToken refreshToken) {
    }

    public record AuthSessionResult(AuthResponse response, IssuedRefreshToken refreshToken) {
    }
}
