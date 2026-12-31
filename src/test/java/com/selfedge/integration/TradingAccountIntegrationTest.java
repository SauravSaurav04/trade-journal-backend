package com.selfedge.integration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.TradingAccountType;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.repository.TradingAccountRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TradingAccountIntegrationTest {

    private static final String ENDPOINT = "/api/v1/trading-accounts";
    private static final Instant T1 = Instant.parse("2026-10-01T12:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-01T12:00:00Z");
    private static final Instant T3 = Instant.parse("2026-12-01T12:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${app.security.jwt.secret}")
    private String jwtSecret;

    @Value("${app.security.jwt.issuer}")
    private String jwtIssuer;

    @AfterEach
    void cleanup() {
        jdbcTemplate.update(
                "DELETE FROM trading_accounts WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@accounts-api-test.local')"
        );
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@accounts-api-test.local'");
    }

    @Test
    void returnsOnlyAuthenticatedUsersAccountsAndIgnoresUserIdQueryParam() throws Exception {
        User userA = createUser("owner-a@accounts-api-test.local");
        User userB = createUser("owner-b@accounts-api-test.local");

        TradingAccount accountA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "IBKR Margin", "Interactive Brokers", TradingAccountType.LIVE, "usd", new BigDecimal("25000")
        ));
        tradingAccountRepository.saveAndFlush(new TradingAccount(
                userB, "Other User Account", "Broker B", TradingAccountType.PAPER, "EUR", new BigDecimal("10000")
        ));

        String tokenA = jwtService.generateAccessToken(userA);

        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .param("userId", userB.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts.length()").value(1))
                .andExpect(jsonPath("$.accounts[0].id").value(accountA.getId().toString()))
                .andExpect(jsonPath("$.accounts[0].name").value("IBKR Margin"))
                .andExpect(jsonPath("$.accounts[0].broker").value("Interactive Brokers"))
                .andExpect(jsonPath("$.accounts[0].accountType").value("LIVE"))
                .andExpect(jsonPath("$.accounts[0].currency").value("USD"))
                .andExpect(jsonPath("$.accounts[0].initialBalance").value("25000.0000"))
                .andExpect(jsonPath("$.accounts[0].archived").value(false))
                .andExpect(jsonPath("$.accounts[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.accounts[0].updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.accounts[0].user").doesNotExist())
                .andExpect(jsonPath("$.accounts[0].userId").doesNotExist())
                .andExpect(jsonPath("$.accounts[0].passwordHash").doesNotExist())
                .andReturn();

        JsonNode initialBalanceNode = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accounts").get(0).get("initialBalance");
        assertTrue(initialBalanceNode.isString(), "initialBalance must be serialized as a JSON string");
        assertEquals("25000.0000", initialBalanceNode.asString());
    }

    @Test
    void returnsActiveAccountsBeforeArchivedOrderedByCreatedAtAscThenIdAsc() throws Exception {
        User user = createUser("ordering@accounts-api-test.local");

        // Archived account created earliest must still appear AFTER active accounts
        UUID archivedEarly = insertAccountRaw(user.getId(), "Archived Early", "Topstep", "FUNDED", "USD",
                new BigDecimal("50000.0000"), true, T1, T1);
        UUID archivedLate = insertAccountRaw(user.getId(), "Archived Late", null, "BACKTEST", "GBP",
                new BigDecimal("10000.0000"), true, T2, T2);
        UUID activeFirst = insertAccountRaw(user.getId(), "Active First", "Broker A", "LIVE", "USD",
                new BigDecimal("25000.5000"), false, T2, T2);
        UUID activeTie1 = insertAccountRaw(user.getId(), "Active Tie 1", "Broker B", "PAPER", "EUR",
                new BigDecimal("0.0000"), false, T3, T3);
        UUID activeTie2 = insertAccountRaw(user.getId(), "Active Tie 2", null, "LIVE", "USD",
                new BigDecimal("1234.5678"), false, T3, T3);

        // Unsigned UUID string order matches PostgreSQL/H2 UUID ASC ordering (Java UUID.compareTo is signed)
        List<UUID> expectedActiveTies = List.of(activeTie1, activeTie2).stream()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();

        List<String> expectedOrder = List.of(
                activeFirst.toString(),
                expectedActiveTies.get(0).toString(),
                expectedActiveTies.get(1).toString(),
                archivedEarly.toString(),
                archivedLate.toString()
        );

        String token = jwtService.generateAccessToken(user);
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode accounts = objectMapper.readTree(result.getResponse().getContentAsString()).get("accounts");
        assertEquals(5, accounts.size());

        List<String> actualOrder = List.of(
                accounts.get(0).get("id").asString(),
                accounts.get(1).get("id").asString(),
                accounts.get(2).get("id").asString(),
                accounts.get(3).get("id").asString(),
                accounts.get(4).get("id").asString()
        );
        assertEquals(expectedOrder, actualOrder);

        // Verify archived flags ordering
        assertFalse(accounts.get(0).get("archived").asBoolean());
        assertFalse(accounts.get(1).get("archived").asBoolean());
        assertFalse(accounts.get(2).get("archived").asBoolean());
        assertTrue(accounts.get(3).get("archived").asBoolean());
        assertTrue(accounts.get(4).get("archived").asBoolean());
    }

    @Test
    void returnsEmptyArrayWhenUserHasNoAccounts() throws Exception {
        User user = createUser("empty@accounts-api-test.local");
        String token = jwtService.generateAccessToken(user);

        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts").isArray())
                .andExpect(jsonPath("$.accounts.length()").value(0));
    }

    @Test
    void formatsInitialBalanceWithFourDecimalPlacesAndPreservesNullBroker() throws Exception {
        User user = createUser("formatting@accounts-api-test.local");

        tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Zero Balance", null, TradingAccountType.PAPER, "USD", null
        ));
        tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Exact Four Scale", "Broker X", TradingAccountType.LIVE, "USD", new BigDecimal("1234.5678")
        ));
        tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "One Decimal", "Broker Y", TradingAccountType.FUNDED, "EUR", new BigDecimal("99.5")
        ));

        String token = jwtService.generateAccessToken(user);
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode accounts = objectMapper.readTree(result.getResponse().getContentAsString()).get("accounts");
        assertEquals(3, accounts.size());

        boolean sawNullBroker = false;
        for (JsonNode account : accounts) {
            JsonNode balance = account.get("initialBalance");
            assertTrue(balance.isString(), "initialBalance must be a JSON string");
            assertTrue(balance.asString().matches("^-?\\d+\\.\\d{4}$"),
                    "Expected scale-4 decimal string, got: " + balance.asString());

            String name = account.get("name").asString();
            if ("Zero Balance".equals(name)) {
                assertEquals("0.0000", balance.asString());
                assertTrue(account.has("broker"), "broker field must be present even when null");
                assertTrue(account.get("broker").isNull(), "broker field must be JSON null");
                sawNullBroker = true;
            } else if ("Exact Four Scale".equals(name)) {
                assertEquals("1234.5678", balance.asString());
            } else if ("One Decimal".equals(name)) {
                assertEquals("99.5000", balance.asString());
            }
        }
        assertTrue(sawNullBroker);
    }

    @Test
    void returnsUnauthorizedForMissingInvalidOrExpiredBearerToken() throws Exception {
        User user = createUser("unauth@accounts-api-test.local");

        // Missing token
        mockMvc.perform(get(ENDPOINT))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.path").value(ENDPOINT));

        // Invalid token
        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.path").value(ENDPOINT));

        // Expired token
        String expiredJwt = createExpiredJwt(user.getId(), user.getEmail());
        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.path").value(ENDPOINT));
    }

    private User createUser(String email) {
        return userRepository.saveAndFlush(new User(
                "Account",
                "Tester",
                email,
                "$2a$10$testhashvalue000000000000000000000000000000000000000",
                UserRole.USER,
                T1,
                "1.0"
        ));
    }

    private UUID insertAccountRaw(
            UUID userId,
            String name,
            String broker,
            String accountType,
            String currency,
            BigDecimal initialBalance,
            boolean archived,
            Instant createdAt,
            Instant updatedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trading_accounts (
                    id, user_id, name, broker, account_type, currency, initial_balance, archived,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, name, broker, accountType, currency, initialBalance, archived,
                Timestamp.from(createdAt), Timestamp.from(updatedAt)
        );
        return id;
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
