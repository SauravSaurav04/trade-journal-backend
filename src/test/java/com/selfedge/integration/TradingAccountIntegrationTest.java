package com.selfedge.integration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.selfedge.entity.AssetClass;
import com.selfedge.entity.ScreenshotCategory;
import com.selfedge.entity.ScreenshotTimeframe;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeScreenshot;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.TradingAccountType;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.repository.StrategyRepository;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeScreenshotRepository;
import com.selfedge.repository.TradingAccountRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.security.JwtService;
import com.selfedge.storage.ScreenshotStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
    private TradeRepository tradeRepository;

    @Autowired
    private TradeScreenshotRepository tradeScreenshotRepository;

    @Autowired
    private StrategyRepository strategyRepository;

    @Autowired
    private ScreenshotStorage screenshotStorage;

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
                "DELETE FROM trade_screenshots WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@accounts-api-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM trades WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@accounts-api-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM strategies WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@accounts-api-test.local')"
        );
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

    @Test
    void createsTradingAccountForAllSupportedTypesAndBothCurrencies() throws Exception {
        User user = createUser("create-types@accounts-api-test.local");
        String token = jwtService.generateAccessToken(user);

        List<String[]> cases = List.of(
                new String[]{"Live USD", "LIVE", "2000", "USD", "2000.0000"},
                new String[]{"Paper INR", "PAPER", "200000", "INR", "200000.0000"},
                new String[]{"Funded USD", "FUNDED", "10000.25", " usd ", "10000.2500"},
                new String[]{"Backtest INR", "BACKTEST", "0", "inr", "0.0000"}
        );

        for (String[] testCase : cases) {
            String name = testCase[0];
            String accountType = testCase[1];
            String balance = testCase[2];
            String currency = testCase[3];
            String expectedFormattedBalance = testCase[4];
            String expectedCurrency = currency.trim().toUpperCase();

            String payload = """
                    {
                      "name": "  %s  ",
                      "accountType": "%s",
                      "initialBalance": %s,
                      "currency": "%s"
                    }
                    """.formatted(name, accountType, balance, currency);

            MvcResult result = mockMvc.perform(post(ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isCreated())
                    .andExpect(header().exists(HttpHeaders.LOCATION))
                    .andExpect(jsonPath("$.id").isNotEmpty())
                    .andExpect(jsonPath("$.name").value(name))
                    .andExpect(jsonPath("$.broker").isEmpty())
                    .andExpect(jsonPath("$.accountType").value(accountType))
                    .andExpect(jsonPath("$.currency").value(expectedCurrency))
                    .andExpect(jsonPath("$.initialBalance").value(expectedFormattedBalance))
                    .andExpect(jsonPath("$.archived").value(false))
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                    .andExpect(jsonPath("$.nextTradeNumber").doesNotExist())
                    .andExpect(jsonPath("$.user").doesNotExist())
                    .andExpect(jsonPath("$.userId").doesNotExist())
                    .andExpect(jsonPath("$.passwordHash").doesNotExist())
                    .andReturn();

            JsonNode created = objectMapper.readTree(result.getResponse().getContentAsString());
            UUID createdId = UUID.fromString(created.get("id").asString());
            assertEquals(
                    "/api/v1/trading-accounts/" + createdId,
                    result.getResponse().getHeader(HttpHeaders.LOCATION)
            );
            assertTrue(created.get("initialBalance").isString());

            TradingAccount persisted = tradingAccountRepository.findByIdAndUserId(createdId, user.getId())
                    .orElseThrow();
            assertEquals(1L, persisted.getNextTradeNumber());
            assertFalse(persisted.isArchived());
            assertEquals(user.getId(), persisted.getUser().getId());

            Integer tradeCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM trades WHERE account_id = ?",
                    Integer.class,
                    createdId
            );
            assertEquals(0, tradeCount);
        }

        // All 4 accounts should appear via GET
        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts.length()").value(4));
    }

    @Test
    void acceptsMaximumNumeric19Scale4InitialBalanceWithoutRounding() throws Exception {
        User user = createUser("create-max-precision@accounts-api-test.local");
        String token = jwtService.generateAccessToken(user);

        String payload = """
                {
                  "name": "Max Precision",
                  "accountType": "LIVE",
                  "initialBalance": 999999999999999.9999,
                  "currency": "USD"
                }
                """;

        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.initialBalance").value("999999999999999.9999"));
    }

    @Test
    void ignoresClientSuppliedUserIdOnCreateAndEnforcesOwnership() throws Exception {
        User userA = createUser("create-owner-a@accounts-api-test.local");
        User userB = createUser("create-owner-b@accounts-api-test.local");
        String tokenA = jwtService.generateAccessToken(userA);
        String tokenB = jwtService.generateAccessToken(userB);

        String payload = """
                {
                  "name": "Isolated Account",
                  "accountType": "LIVE",
                  "initialBalance": 5000,
                  "currency": "USD",
                  "userId": "%s"
                }
                """.formatted(userB.getId());

        MvcResult result = mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andReturn();

        UUID createdId = UUID.fromString(
                objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString()
        );
        assertTrue(tradingAccountRepository.existsByIdAndUserId(createdId, userA.getId()));
        assertFalse(tradingAccountRepository.existsByIdAndUserId(createdId, userB.getId()));

        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts.length()").value(0));
    }

    @Test
    void rejectsInvalidCreatePayloadsWithBadRequest() throws Exception {
        User user = createUser("create-validation@accounts-api-test.local");
        String token = jwtService.generateAccessToken(user);

        String tooLongName = "A".repeat(101);
        List<String> invalidPayloads = List.of(
                // Missing name
                """
                {"accountType":"LIVE","initialBalance":1000,"currency":"USD"}
                """,
                // Blank name
                """
                {"name":"   ","accountType":"LIVE","initialBalance":1000,"currency":"USD"}
                """,
                // Name exceeds 100 chars
                """
                {"name":"%s","accountType":"LIVE","initialBalance":1000,"currency":"USD"}
                """.formatted(tooLongName),
                // Missing accountType
                """
                {"name":"Test","initialBalance":1000,"currency":"USD"}
                """,
                // Invalid accountType
                """
                {"name":"Test","accountType":"DEMO","initialBalance":1000,"currency":"USD"}
                """,
                // Missing initialBalance
                """
                {"name":"Test","accountType":"LIVE","currency":"USD"}
                """,
                // Negative initialBalance
                """
                {"name":"Test","accountType":"LIVE","initialBalance":-1,"currency":"USD"}
                """,
                // Excessive decimal precision (> 4 fractional digits)
                """
                {"name":"Test","accountType":"LIVE","initialBalance":100.12345,"currency":"USD"}
                """,
                // Excessive integer precision (> 15 integer digits)
                """
                {"name":"Test","accountType":"LIVE","initialBalance":1000000000000000,"currency":"USD"}
                """,
                // Missing currency
                """
                {"name":"Test","accountType":"LIVE","initialBalance":1000}
                """,
                // Unsupported currency (EUR)
                """
                {"name":"Test","accountType":"LIVE","initialBalance":1000,"currency":"EUR"}
                """,
                // Unsupported currency (GBP)
                """
                {"name":"Test","accountType":"LIVE","initialBalance":1000,"currency":"GBP"}
                """
        );

        for (String payload : invalidPayloads) {
            mockMvc.perform(post(ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.path").value(ENDPOINT));
        }

        // Unauthenticated POST must return 401
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Unauth","accountType":"LIVE","initialBalance":1000,"currency":"USD"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // No accounts persisted for failed requests
        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accounts.length()").value(0));
    }

    @Test
    void persistsOptionalBrokerTrimsWhitespaceAndNormalizesBlankToNull() throws Exception {
        User user = createUser("create-broker@accounts-api-test.local");
        String token = jwtService.generateAccessToken(user);

        // With broker (trimmed)
        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Prop Funded","broker":"  FTMO  ","accountType":"FUNDED","initialBalance":50000,"currency":"USD"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.broker").value("FTMO"));

        // Whitespace-only broker normalized to null
        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Blank Broker","broker":"   ","accountType":"LIVE","initialBalance":1000,"currency":"USD"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.broker").isEmpty());

        // Overlong broker (>100 chars) rejected with 400
        mockMvc.perform(post(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Too Long","broker":"%s","accountType":"LIVE","initialBalance":1000,"currency":"USD"}
                                """.formatted("B".repeat(101))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("broker"));
    }

    @Test
    void deletesAccountWithTradesAndScreenshotsWhilePreservingOtherAccountsUsersAndStrategies() throws Exception {
        User userA = createUser("del-owner-a@accounts-api-test.local");
        User userB = createUser("del-owner-b@accounts-api-test.local");
        String tokenA = jwtService.generateAccessToken(userA);
        String tokenB = jwtService.generateAccessToken(userB);

        Strategy strategyA = strategyRepository.saveAndFlush(new Strategy(userA, "Breakout", "Keep me"));
        TradingAccount targetAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "Disposable", "FTMO", TradingAccountType.FUNDED, "USD", new BigDecimal("50000")
        ));
        TradingAccount otherAccountA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "Keep Account", "Exness", TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));
        TradingAccount accountB = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userB, "User B Account", "IC Markets", TradingAccountType.LIVE, "INR", new BigDecimal("100000")
        ));

        Trade targetTrade = tradeRepository.saveAndFlush(new Trade(
                userA, targetAccount, strategyA, 1L, "EURUSD", AssetClass.FOREX,
                TradeSide.BUY, new BigDecimal("1.1000"), new BigDecimal("1"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null, T1, null
        ));
        Trade keepTradeA = tradeRepository.saveAndFlush(new Trade(
                userA, otherAccountA, strategyA, 1L, "GBPUSD", AssetClass.FOREX,
                TradeSide.SELL, new BigDecimal("1.2500"), new BigDecimal("1"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null, T1, null
        ));

        String storageKey = userA.getId() + "/" + targetAccount.getId() + "/entry/5m/" + UUID.randomUUID() + ".png";
        screenshotStorage.store(storageKey, new byte[]{1, 2, 3, 4}, "image/png");
        tradeScreenshotRepository.saveAndFlush(new TradeScreenshot(
                userA, targetTrade, ScreenshotCategory.ENTRY, ScreenshotTimeframe.M5,
                storageKey, "chart.png", "image/png", 4L, 100, 100
        ));

        // Cross-user delete must return 404 without deleting anything
        mockMvc.perform(delete(ENDPOINT + "/" + targetAccount.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        assertTrue(tradingAccountRepository.existsByIdAndUserId(targetAccount.getId(), userA.getId()));
        assertTrue(screenshotStorage.exists(storageKey));

        // Unauthenticated delete returns 401
        mockMvc.perform(delete(ENDPOINT + "/" + targetAccount.getId()))
                .andExpect(status().isUnauthorized());

        // Non-existent account returns 404
        mockMvc.perform(delete(ENDPOINT + "/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isNotFound());

        // Owner delete succeeds with 204 and removes account, trade, screenshot row, and disk file
        mockMvc.perform(delete(ENDPOINT + "/" + targetAccount.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isNoContent());

        assertFalse(tradingAccountRepository.existsById(targetAccount.getId()));
        assertFalse(tradeRepository.existsById(targetTrade.getId()));
        assertEquals(0, tradeScreenshotRepository.findAllByTradeIdAndUserIdOrderByCreatedAtAscIdAsc(
                targetTrade.getId(), userA.getId()).size());
        assertFalse(screenshotStorage.exists(storageKey));

        // Other accounts, other trades, other user's account, and user-scoped strategy remain intact
        assertTrue(tradingAccountRepository.existsByIdAndUserId(otherAccountA.getId(), userA.getId()));
        assertTrue(tradeRepository.existsById(keepTradeA.getId()));
        assertTrue(tradingAccountRepository.existsByIdAndUserId(accountB.getId(), userB.getId()));
        assertTrue(strategyRepository.existsById(strategyA.getId()));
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
