package com.selfedge.integration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.selfedge.entity.RefreshToken;
import com.selfedge.entity.User;
import com.selfedge.repository.RefreshTokenRepository;
import com.selfedge.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuthIntegrationTest {

    private static final String COOKIE_NAME = "selfedge_refresh_token";
    private static final String DEFAULT_PASSWORD = "SecurePassword123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Value("${app.security.jwt.secret}")
    private String jwtSecret;

    @Value("${app.security.jwt.issuer}")
    private String jwtIssuer;

    @BeforeEach
    void cleanDatabase() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void registerCreatesUserWithBcryptHashAndSetsSessionRefreshCookie() throws Exception {
        String payload = """
                {
                  "firstName": "  John ",
                  "lastName": " Doe  ",
                  "email": "  John.Doe@Example.COM ",
                  "password": "%s",
                  "acceptedTerms": true
                }
                """.formatted(DEFAULT_PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.firstName").value("John"))
                .andExpect(jsonPath("$.lastName").value("Doe"))
                .andExpect(jsonPath("$.email").value("john.doe@example.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(header().exists(HttpHeaders.SET_COOKIE))
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        assertTrue(setCookie.contains(COOKIE_NAME + "="));
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("Secure"));
        assertTrue(setCookie.contains("SameSite=Lax"));
        assertTrue(setCookie.contains("Path=/api/v1/auth"));
        assertFalse(setCookie.contains("Max-Age="), "Registration cookie should be a session cookie");

        User saved = userRepository.findByEmail("john.doe@example.com").orElseThrow();
        assertNotEquals(DEFAULT_PASSWORD, saved.getPasswordHash());
        assertTrue(saved.getPasswordHash().startsWith("$2"));
        assertTrue(passwordEncoder.matches(DEFAULT_PASSWORD, saved.getPasswordHash()));
        assertNotNull(saved.getTermsAcceptedAt());
        assertEquals("1.0", saved.getTermsVersion());
    }

    @Test
    void registerDuplicateEmailReturnsConflictCaseInsensitive() throws Exception {
        registerUser("John", "Doe", "john@example.com", DEFAULT_PASSWORD);

        String duplicatePayload = """
                {
                  "firstName": "Johnny",
                  "lastName": "Duplicate",
                  "email": "JOHN@EXAMPLE.COM",
                  "password": "%s",
                  "acceptedTerms": true
                }
                """.formatted(DEFAULT_PASSWORD);

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicatePayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.path").value("/api/v1/auth/register"));
    }

    @Test
    void registerValidationErrorsReturnBadRequest() throws Exception {
        // Invalid email
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"John","lastName":"Doe","email":"not-an-email","password":"SecurePassword123!","acceptedTerms":true}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"));

        // Missing first name
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"  ","lastName":"Doe","email":"john@example.com","password":"SecurePassword123!","acceptedTerms":true}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("firstName"));

        // Missing last name
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"John","lastName":"","email":"john@example.com","password":"SecurePassword123!","acceptedTerms":true}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("lastName"));

        // Short password (< 8)
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"John","lastName":"Doe","email":"john@example.com","password":"short","acceptedTerms":true}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("password"));

        // Terms not accepted
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"John","lastName":"Doe","email":"john@example.com","password":"SecurePassword123!","acceptedTerms":false}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("acceptedTerms"));
    }

    @Test
    void loginWithRememberMeTrueIssuesAccessTokenAndPersistentRefreshCookie() throws Exception {
        registerUser("Jane", "Trader", "jane@example.com", DEFAULT_PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"JANE@example.com","password":"%s","rememberMe":true}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.email").value("jane@example.com"))
                .andExpect(jsonPath("$.user.firstName").value("Jane"))
                .andExpect(jsonPath("$.user.lastName").value("Trader"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("Secure"));
        assertTrue(setCookie.contains("SameSite=Lax"));
        assertTrue(setCookie.contains("Path=/api/v1/auth"));
        assertTrue(setCookie.contains("Max-Age=2592000"), "rememberMe=true must set 30-day persistent cookie");

        String rawToken = extractCookieValue(setCookie);
        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains(rawToken), "Refresh token must never appear in JSON response body");

        Optional<RefreshToken> stored = refreshTokenRepository.findByTokenHash(sha256Hex(rawToken));
        assertTrue(stored.isPresent(), "Only SHA-256 hash of refresh token should be stored in database");
        assertTrue(stored.get().isRememberMe());
    }

    @Test
    void loginWithRememberMeFalseIssuesSessionRefreshCookie() throws Exception {
        registerUser("Sam", "Trader", "sam@example.com", DEFAULT_PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"sam@example.com","password":"%s","rememberMe":false}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("HttpOnly"));
        assertFalse(setCookie.contains("Max-Age="), "rememberMe=false must issue a session cookie");
    }

    @Test
    void loginInvalidCredentialsReturnsGenericUnauthorizedMessage() throws Exception {
        registerUser("Alex", "Trader", "alex@example.com", DEFAULT_PASSWORD);

        MvcResult wrongPassword = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"alex@example.com","password":"WrongPassword1!","rememberMe":false}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password."))
                .andReturn();

        MvcResult unknownEmail = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"missing@example.com","password":"WrongPassword1!","rememberMe":false}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password."))
                .andReturn();

        String msg1 = objectMapper.readTree(wrongPassword.getResponse().getContentAsString()).get("message").asString();
        String msg2 = objectMapper.readTree(unknownEmail.getResponse().getContentAsString()).get("message").asString();
        assertEquals(msg1, msg2);
    }

    @Test
    void loginValidationErrorsReturnBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"","password":"%s","rememberMe":false}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"john@example.com","password":"","rememberMe":false}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("password"));
    }

    @Test
    void refreshRotatesTokenAndRevokesPreviousToken() throws Exception {
        registerUser("Chris", "Trader", "chris@example.com", DEFAULT_PASSWORD);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"chris@example.com","password":"%s","rememberMe":true}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();

        String oldRefreshToken = extractCookieValue(loginResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));

        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie(COOKIE_NAME, oldRefreshToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.email").value("chris@example.com"))
                .andReturn();

        String newSetCookie = refreshResult.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        String newRefreshToken = extractCookieValue(newSetCookie);
        assertNotEquals(oldRefreshToken, newRefreshToken);
        assertTrue(newSetCookie.contains("Max-Age=2592000"), "Rotated cookie should preserve rememberMe persistence");

        RefreshToken oldEntity = refreshTokenRepository.findByTokenHash(sha256Hex(oldRefreshToken)).orElseThrow();
        RefreshToken newEntity = refreshTokenRepository.findByTokenHash(sha256Hex(newRefreshToken)).orElseThrow();
        assertTrue(oldEntity.isRevoked());
        assertEquals(newEntity.getId(), oldEntity.getReplacedByTokenId());

        // Presenting revoked old token must fail with 401 AND revoke active replacement token (reuse detection)
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie(COOKIE_NAME, oldRefreshToken)))
                .andExpect(status().isUnauthorized());

        RefreshToken reloadedNew = refreshTokenRepository.findByTokenHash(sha256Hex(newRefreshToken)).orElseThrow();
        assertTrue(reloadedNew.isRevoked(), "Active tokens should be revoked when refresh token reuse is detected");
    }

    @Test
    void refreshRejectsMissingAndExpiredTokens() throws Exception {
        // Missing cookie
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized());

        // Expired token
        User user = userRepository.save(new User(
                "Pat",
                "Expired",
                "pat@example.com",
                passwordEncoder.encode(DEFAULT_PASSWORD),
                com.selfedge.entity.UserRole.USER,
                Instant.now(),
                "1.0"
        ));
        String rawExpired = "expired-opaque-token-value-1234567890";
        refreshTokenRepository.save(new RefreshToken(
                user,
                sha256Hex(rawExpired),
                false,
                Instant.now().minusSeconds(60)
        ));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie(COOKIE_NAME, rawExpired)))
                .andExpect(status().isUnauthorized());

        RefreshToken reloaded = refreshTokenRepository.findByTokenHash(sha256Hex(rawExpired)).orElseThrow();
        assertTrue(reloaded.isRevoked());
    }

    @Test
    void logoutRevokesSessionClearsCookieAndIsIdempotent() throws Exception {
        registerUser("Taylor", "Trader", "taylor@example.com", DEFAULT_PASSWORD);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"taylor@example.com","password":"%s","rememberMe":true}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();

        String refreshToken = extractCookieValue(loginResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie(COOKIE_NAME, refreshToken)))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")));

        RefreshToken revoked = refreshTokenRepository.findByTokenHash(sha256Hex(refreshToken)).orElseThrow();
        assertTrue(revoked.isRevoked());

        // Repeated logout with same revoked cookie succeeds safely
        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie(COOKIE_NAME, refreshToken)))
                .andExpect(status().isNoContent());

        // Logout with no cookie succeeds safely
        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isNoContent());
    }

    @Test
    void currentUserEndpointRequiresValidNonExpiredBearerToken() throws Exception {
        registerUser("Morgan", "Trader", "morgan@example.com", DEFAULT_PASSWORD);

        // Missing token
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Invalid token
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized());

        // Login and access with valid token
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"morgan@example.com","password":"%s","rememberMe":false}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginJson.get("accessToken").asString();
        String userId = loginJson.get("user").get("id").asString();

        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.firstName").value("Morgan"))
                .andExpect(jsonPath("$.lastName").value("Trader"))
                .andExpect(jsonPath("$.email").value("morgan@example.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        // Expired token
        String expiredJwt = createExpiredJwt(UUID.fromString(userId), "morgan@example.com");
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void corsAllowsConfiguredFrontendOriginWithCredentials() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));

        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, not("https://evil.example.com")));
    }

    @Test
    void updateCurrentUserProfileUpdatesFirstAndLastNameAndEnforcesOwnership() throws Exception {
        registerUser("Alice", "Initial", "alice@example.com", DEFAULT_PASSWORD);
        registerUser("Bob", "Other", "bob@example.com", DEFAULT_PASSWORD);

        String aliceToken = loginAndGetToken("alice@example.com", DEFAULT_PASSWORD).accessToken();
        User bob = userRepository.findByEmail("bob@example.com").orElseThrow();

        // Update Alice's profile (attempting to supply Bob's id/email must be ignored)
        mockMvc.perform(put("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "id": "%s",
                                  "firstName": "  Alice Updated  ",
                                  "lastName": "  Trader  ",
                                  "email": "hacked@example.com"
                                }
                                """.formatted(bob.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Alice Updated"))
                .andExpect(jsonPath("$.lastName").value("Trader"))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        User reloadedAlice = userRepository.findByEmail("alice@example.com").orElseThrow();
        assertEquals("Alice Updated", reloadedAlice.getFirstName());
        assertEquals("Trader", reloadedAlice.getLastName());

        User reloadedBob = userRepository.findByEmail("bob@example.com").orElseThrow();
        assertEquals("Bob", reloadedBob.getFirstName());
        assertEquals("Other", reloadedBob.getLastName());

        // GET /api/v1/users/me returns the updated profile
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Alice Updated"))
                .andExpect(jsonPath("$.lastName").value("Trader"));

        // Validation: blank first/last name and >100 chars rejected
        mockMvc.perform(put("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"   ","lastName":"Trader"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("firstName"));

        mockMvc.perform(put("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"Alice","lastName":"%s"}
                                """.formatted("X".repeat(101))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("lastName"));

        // Unauthenticated request rejected
        mockMvc.perform(put("/api/v1/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"Alice","lastName":"Trader"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void changePasswordReencodesPasswordRevokesAllRefreshTokensAndRejectsOldPassword() throws Exception {
        String newPassword = "NewSecurePassword456!";
        registerUser("Dana", "Trader", "dana@example.com", DEFAULT_PASSWORD);

        LoginSession session1 = loginAndGetToken("dana@example.com", DEFAULT_PASSWORD);
        LoginSession session2 = loginAndGetToken("dana@example.com", DEFAULT_PASSWORD);

        // Wrong current password rejected with 400
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session1.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"WrongPassword999!","newPassword":"%s"}
                                """.formatted(newPassword)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Current password is incorrect."));

        // Same password rejected with 400
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session1.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"%s","newPassword":"%s"}
                                """.formatted(DEFAULT_PASSWORD, DEFAULT_PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("New password must be different from your current password."));

        // Short new password rejected with 400
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session1.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"%s","newPassword":"short"}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("newPassword"));

        // Unauthenticated request rejected with 401
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"%s","newPassword":"%s"}
                                """.formatted(DEFAULT_PASSWORD, newPassword)))
                .andExpect(status().isUnauthorized());

        // Valid password change succeeds, clears cookie, and revokes ALL active refresh tokens
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session1.accessToken())
                        .cookie(new Cookie(COOKIE_NAME, session1.refreshToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"%s","newPassword":"%s"}
                                """.formatted(DEFAULT_PASSWORD, newPassword)))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")));

        // Verify password hash is BCrypt-encoded and differs from plain text
        User reloaded = userRepository.findByEmail("dana@example.com").orElseThrow();
        assertNotEquals(newPassword, reloaded.getPasswordHash());
        assertTrue(reloaded.getPasswordHash().startsWith("$2"));
        assertTrue(passwordEncoder.matches(newPassword, reloaded.getPasswordHash()));
        assertFalse(passwordEncoder.matches(DEFAULT_PASSWORD, reloaded.getPasswordHash()));

        // Both previous refresh tokens must be revoked and rejected
        assertTrue(refreshTokenRepository.findByTokenHash(sha256Hex(session1.refreshToken())).orElseThrow().isRevoked());
        assertTrue(refreshTokenRepository.findByTokenHash(sha256Hex(session2.refreshToken())).orElseThrow().isRevoked());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie(COOKIE_NAME, session1.refreshToken())))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie(COOKIE_NAME, session2.refreshToken())))
                .andExpect(status().isUnauthorized());

        // Old password no longer logs in
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"dana@example.com","password":"%s","rememberMe":false}
                                """.formatted(DEFAULT_PASSWORD)))
                .andExpect(status().isUnauthorized());

        // New password logs in successfully
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"dana@example.com","password":"%s","rememberMe":false}
                                """.formatted(newPassword)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    private record LoginSession(String accessToken, String refreshToken) {
    }

    private LoginSession loginAndGetToken(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s","rememberMe":true}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        String accessToken = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken").asString();
        String refreshToken = extractCookieValue(result.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        return new LoginSession(accessToken, refreshToken);
    }

    private void registerUser(String firstName, String lastName, String email, String password) throws Exception {
        String payload = """
                {
                  "firstName": "%s",
                  "lastName": "%s",
                  "email": "%s",
                  "password": "%s",
                  "acceptedTerms": true
                }
                """.formatted(firstName, lastName, email, password);

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());
    }

    private String extractCookieValue(String setCookieHeader) {
        assertNotNull(setCookieHeader);
        String prefix = COOKIE_NAME + "=";
        int start = setCookieHeader.indexOf(prefix);
        assertTrue(start >= 0, "Expected cookie " + COOKIE_NAME + " in Set-Cookie header");
        int valueStart = start + prefix.length();
        int valueEnd = setCookieHeader.indexOf(';', valueStart);
        return valueEnd >= 0
                ? setCookieHeader.substring(valueStart, valueEnd)
                : setCookieHeader.substring(valueStart);
    }

    private String sha256Hex(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hashed);
    }

    private String createExpiredJwt(UUID userId, String email) {
        SecretKey key = new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        Instant issuedAt = Instant.now().minusSeconds(1800);
        Instant expiresAt = Instant.now().minusSeconds(900);

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwtIssuer)
                .subject(userId.toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("email", email)
                .claim("role", "USER")
                .build();

        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
