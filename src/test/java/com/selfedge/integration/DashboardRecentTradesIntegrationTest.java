package com.selfedge.integration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.TradingAccountType;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.repository.StrategyRepository;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradingAccountRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.security.JwtService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class DashboardRecentTradesIntegrationTest {

    private static final String ENDPOINT = "/api/v1/dashboard/recent-trades";
    private final Map<UUID, AtomicLong> tradeNumberSeq = new ConcurrentHashMap<>();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private StrategyRepository strategyRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Value("${app.security.jwt.secret}")
    private String jwtSecret;

    @Value("${app.security.jwt.issuer}")
    private String jwtIssuer;

    @AfterEach
    void cleanup() {
        jdbcTemplate.update(
                "DELETE FROM trades WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@recent-trades-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM strategies WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@recent-trades-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM trading_accounts WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@recent-trades-test.local')"
        );
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@recent-trades-test.local'");
    }

    @Test
    void returnsLatestFiveTradesWithDeterministicOrderingNullableFieldsAndNoNPlusOne() throws Exception {
        User user = createUser("recent@recent-trades-test.local");
        User otherUser = createUser("other@recent-trades-test.local");

        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Main Live", "IBKR", TradingAccountType.LIVE, "USD", new BigDecimal("25000.0000")
        ));
        TradingAccount secondAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Second Paper", "IBKR", TradingAccountType.PAPER, "EUR", new BigDecimal("10000.0000")
        ));
        TradingAccount otherAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                otherUser, "Other Account", "Broker", TradingAccountType.LIVE, "USD", new BigDecimal("50000.0000")
        ));

        Strategy s1 = strategyRepository.saveAndFlush(new Strategy(user, "Opening Range Breakout", null));
        Strategy s2 = strategyRepository.saveAndFlush(new Strategy(user, "VWAP Reclaim", null));
        Strategy s3 = strategyRepository.saveAndFlush(new Strategy(user, "Mean Reversion", null));
        Strategy s4 = strategyRepository.saveAndFlush(new Strategy(user, "Momentum Flag", null));

        // Older trades (excluded by top-5 limit)
        saveClosedTrade(user, account, s1, "OLD1", AssetClass.STOCK, TradeSide.BUY,
                "100.00", "105.00", "10", "1.00", "0.00", "50.00",
                "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z");
        saveClosedTrade(user, account, s2, "OLD2", AssetClass.STOCK, TradeSide.SELL,
                "100.00", "98.00", "10", "1.00", "0.00", "40.00",
                "2026-01-01T10:00:00Z", "2026-01-01T12:00:00Z");

        // Trade in another account of same user and another user -> must NEVER appear
        saveOpenTrade(user, secondAccount, null, "OTHER_ACC", AssetClass.STOCK, TradeSide.BUY,
                "50.00", "1", "0.00", "0.00", null, "2026-12-28T20:00:00Z");
        saveOpenTrade(otherUser, otherAccount, null, "LEAK", AssetClass.STOCK, TradeSide.BUY,
                "50.00", "1", "0.00", "0.00", null, "2026-12-28T21:00:00Z");

        // Latest 5 trades for account (including tie on openedAt, OPEN & CLOSED, nullable strategy):
        // Oldest of the 5: CLOSED with strategy s1; gross = (195-190.5)*50 = 225, net = 225 - 2.5 - 1 = 221.5000, R = 2.2150
        Trade t5 = saveClosedTrade(user, account, s1, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                "190.50", "195.00", "50", "2.50", "1.00", "100.00",
                "2026-12-20T14:35:00Z", "2026-12-20T16:10:00Z");
        // Tie pair at 2026-12-25T10:00:00Z -> ordered by unsigned UUID id DESC
        Trade tieA = saveClosedTrade(user, account, s2, "MSFT", AssetClass.STOCK, TradeSide.SELL,
                "420.1234", "415.00", "10", "2.00", "-0.50", null,
                "2026-12-25T10:00:00Z", "2026-12-25T11:00:00Z");
        Trade tieB = saveClosedTrade(user, account, s3, "NVDA", AssetClass.STOCK, TradeSide.BUY,
                "130.00", "135.00", "20", "1.50", "0.00", "50.00",
                "2026-12-25T10:00:00Z", "2026-12-25T12:00:00Z");
        // 2nd newest: CLOSED with strategy s4
        Trade t2 = saveClosedTrade(user, account, s4, "TSLA", AssetClass.OPTIONS, TradeSide.BUY,
                "5.25", "7.50", "2", "1.30", "0.00", "1.50",
                "2026-12-27T14:00:00Z", "2026-12-27T15:00:00Z");
        // Newest: OPEN with null strategy, null exitPrice, null plannedRisk, null netPnl, null rMultiple, null closedAt, negative swapFee
        Trade t1 = saveOpenTrade(user, account, null, "EUR/USD", AssetClass.FOREX, TradeSide.SELL,
                "1.08451234", "100000", "7.50", "-1.25", null, "2026-12-28T09:00:00Z");

        List<UUID> expectedTies = List.of(tieA.getId(), tieB.getId()).stream()
                .sorted(Comparator.comparing(UUID::toString).reversed())
                .toList();
        List<String> expectedIds = List.of(
                t1.getId().toString(),
                t2.getId().toString(),
                expectedTies.get(0).toString(),
                expectedTies.get(1).toString(),
                t5.getId().toString()
        );

        String token = jwtService.generateAccessToken(user);

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        // Pass dateRange=TODAY + userId=otherUser to confirm date-range filtering is NOT applied and userId is ignored
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "TODAY")
                        .param("userId", otherUser.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(account.getId().toString()))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.trades.length()").value(5))
                .andReturn();

        // At most 3 statements: 1 account ownership check + 1 @EntityGraph page fetch + 1 count query (no N+1 per trade!)
        long statementsExecuted = stats.getPrepareStatementCount();
        assertTrue(statementsExecuted <= 3,
                "Expected <= 3 SQL statements (no N+1), but executed: " + statementsExecuted);

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        JsonNode trades = root.get("trades");
        for (int i = 0; i < 5; i++) {
            assertEquals(expectedIds.get(i), trades.get(i).get("id").asString());
        }

        // Verify newest OPEN trade with nullable fields explicitly serialized as null
        JsonNode newest = trades.get(0);
        assertEquals(t1.getTradeNumber().longValue(), newest.get("tradeNumber").asLong());
        assertEquals("EUR/USD", newest.get("instrument").asString());
        assertEquals("FOREX", newest.get("assetClass").asString());
        assertEquals("SELL", newest.get("side").asString());
        assertEquals("OPEN", newest.get("status").asString());
        assertTrue(newest.has("strategyId") && newest.get("strategyId").isNull());
        assertTrue(newest.has("strategyName") && newest.get("strategyName").isNull());
        assertEquals("1.08451234", newest.get("entryPrice").asString());
        assertTrue(newest.get("entryPrice").isString());
        assertTrue(newest.has("exitPrice") && newest.get("exitPrice").isNull());
        assertEquals("100000.00000000", newest.get("quantity").asString());
        assertEquals("7.5000", newest.get("fees").asString());
        assertEquals("-1.2500", newest.get("swapFee").asString());
        assertTrue(newest.get("swapFee").isString());
        assertTrue(newest.has("plannedRisk") && newest.get("plannedRisk").isNull());
        assertTrue(newest.has("netPnl") && newest.get("netPnl").isNull());
        assertTrue(newest.has("rMultiple") && newest.get("rMultiple").isNull());
        assertEquals("2026-12-28T09:00:00Z", newest.get("openedAt").asString());
        assertTrue(newest.has("closedAt") && newest.get("closedAt").isNull());
        assertFalse(newest.has("symbol"));
        assertFalse(newest.has("direction"));
        assertFalse(newest.has("user"));
        assertFalse(newest.has("userId"));

        // Verify CLOSED trade with null plannedRisk explicitly serializes null
        JsonNode closedNullRisk = null;
        for (int i = 0; i < trades.size(); i++) {
            if (tieA.getId().toString().equals(trades.get(i).get("id").asString())) {
                closedNullRisk = trades.get(i);
                break;
            }
        }
        assertTrue(closedNullRisk != null);
        assertEquals("CLOSED", closedNullRisk.get("status").asString());
        assertTrue(closedNullRisk.has("plannedRisk") && closedNullRisk.get("plannedRisk").isNull());
        assertTrue(closedNullRisk.has("rMultiple") && closedNullRisk.get("rMultiple").isNull());

        // Verify oldest of the 5 (CLOSED with strategy details and exact decimal string scales)
        JsonNode fifth = trades.get(4);
        assertEquals(t5.getTradeNumber().longValue(), fifth.get("tradeNumber").asLong());
        assertEquals("AAPL", fifth.get("instrument").asString());
        assertEquals("BUY", fifth.get("side").asString());
        assertEquals("CLOSED", fifth.get("status").asString());
        assertEquals(s1.getId().toString(), fifth.get("strategyId").asString());
        assertEquals("Opening Range Breakout", fifth.get("strategyName").asString());
        assertEquals("190.50000000", fifth.get("entryPrice").asString());
        assertEquals("195.00000000", fifth.get("exitPrice").asString());
        assertEquals("50.00000000", fifth.get("quantity").asString());
        assertEquals("2.5000", fifth.get("fees").asString());
        assertEquals("1.0000", fifth.get("swapFee").asString());
        assertEquals("100.0000", fifth.get("plannedRisk").asString());
        assertTrue(fifth.get("plannedRisk").isString());
        assertEquals("221.5000", fifth.get("netPnl").asString());
        assertEquals("2.2150", fifth.get("rMultiple").asString());
        assertEquals("2026-12-20T14:35:00Z", fifth.get("openedAt").asString());
        assertEquals("2026-12-20T16:10:00Z", fifth.get("closedAt").asString());
    }

    @Test
    void returnsFewerThanFiveAndEmptyArrayWhenAccountHasFewOrNoTrades() throws Exception {
        User user = createUser("few@recent-trades-test.local");
        TradingAccount emptyAcc = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Empty", null, TradingAccountType.PAPER, "USD", new BigDecimal("10000.0000")
        ));
        TradingAccount twoAcc = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Two Trades", null, TradingAccountType.LIVE, "EUR", new BigDecimal("10000.0000")
        ));
        saveOpenTrade(user, twoAcc, null, "BTC", AssetClass.CRYPTO, TradeSide.BUY,
                "95000.00", "0.1", "5.00", "0.00", "125.4567", "2026-12-28T08:00:00Z");
        saveClosedTrade(user, twoAcc, null, "ETH", AssetClass.CRYPTO, TradeSide.BUY,
                "3000.00", "3100.00", "1", "2.00", "0.00", "0",
                "2026-12-27T08:00:00Z", "2026-12-27T10:00:00Z");

        String token = jwtService.generateAccessToken(user);

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", emptyAcc.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(emptyAcc.getId().toString()))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.trades").isArray())
                .andExpect(jsonPath("$.trades.length()").value(0));

        MvcResult twoTradesResult = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", twoAcc.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.trades.length()").value(2))
                .andExpect(jsonPath("$.trades[0].instrument").value("BTC"))
                .andExpect(jsonPath("$.trades[1].instrument").value("ETH"))
                .andReturn();

        JsonNode twoTrades = objectMapper.readTree(twoTradesResult.getResponse().getContentAsString()).get("trades");
        // OPEN trade with non-null fractional plannedRisk keeps closing fields null
        JsonNode btc = twoTrades.get(0);
        assertEquals("OPEN", btc.get("status").asString());
        assertTrue(btc.get("plannedRisk").isString());
        assertEquals("125.4567", btc.get("plannedRisk").asString());
        assertTrue(btc.has("exitPrice") && btc.get("exitPrice").isNull());
        assertTrue(btc.has("netPnl") && btc.get("netPnl").isNull());
        assertTrue(btc.has("rMultiple") && btc.get("rMultiple").isNull());
        assertTrue(btc.has("closedAt") && btc.get("closedAt").isNull());

        // CLOSED trade with zero plannedRisk serializes "0.0000" as a JSON string (not null or numeric 0)
        JsonNode eth = twoTrades.get(1);
        assertEquals("CLOSED", eth.get("status").asString());
        assertTrue(eth.has("plannedRisk") && !eth.get("plannedRisk").isNull());
        assertTrue(eth.get("plannedRisk").isString());
        assertEquals("0.0000", eth.get("plannedRisk").asString());
        assertTrue(eth.has("rMultiple") && eth.get("rMultiple").isNull());
    }

    @Test
    void allowsArchivedAccountAndEnforces401400404ErrorCodes() throws Exception {
        User userA = createUser("sec-a@recent-trades-test.local");
        User userB = createUser("sec-b@recent-trades-test.local");

        TradingAccount archivedA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "Archived", null, TradingAccountType.FUNDED, "USD", new BigDecimal("5000.0000")
        ));
        archivedA.archive();
        tradingAccountRepository.saveAndFlush(archivedA);
        saveOpenTrade(userA, archivedA, null, "ES", AssetClass.FUTURES, TradeSide.BUY,
                "5800.00", "1", "4.50", "0.00", null, "2026-10-01T14:00:00Z");

        String tokenA = jwtService.generateAccessToken(userA);
        String tokenB = jwtService.generateAccessToken(userB);

        // Archived account owned by user A remains readable
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades.length()").value(1))
                .andExpect(jsonPath("$.trades[0].instrument").value("ES"));

        // Another user's account -> 404
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        // Nonexistent account -> 404
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", UUID.randomUUID().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        // Missing / invalid / expired JWT -> 401
        mockMvc.perform(get(ENDPOINT).param("accountId", archivedA.getId().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + createExpiredJwt(userA.getId(), userA.getEmail())))
                .andExpect(status().isUnauthorized());

        // Missing / malformed accountId -> 400
        mockMvc.perform(get(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", "not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
    }

    private User createUser(String email) {
        return userRepository.saveAndFlush(new User(
                "Recent",
                "Tester",
                email,
                "$2a$10$testhashvalue000000000000000000000000000000000000000",
                UserRole.USER,
                Instant.parse("2026-01-01T00:00:00Z"),
                "1.0"
        ));
    }

    private Trade saveClosedTrade(
            User user,
            TradingAccount account,
            Strategy strategy,
            String instrument,
            AssetClass assetClass,
            TradeSide side,
            String entryPrice,
            String exitPrice,
            String quantity,
            String fees,
            String swapFee,
            String plannedRisk,
            String openedAt,
            String closedAt
    ) {
        Trade trade = new Trade(
                user, account, strategy, nextTradeNumber(account.getId()), instrument, assetClass, side,
                new BigDecimal(entryPrice), new BigDecimal(quantity),
                null, null, new BigDecimal(fees), new BigDecimal(swapFee),
                plannedRisk != null ? new BigDecimal(plannedRisk) : null,
                Instant.parse(openedAt), null
        );
        trade.close(new BigDecimal(exitPrice), Instant.parse(closedAt));
        return tradeRepository.saveAndFlush(trade);
    }

    private Trade saveOpenTrade(
            User user,
            TradingAccount account,
            Strategy strategy,
            String instrument,
            AssetClass assetClass,
            TradeSide side,
            String entryPrice,
            String quantity,
            String fees,
            String swapFee,
            String plannedRisk,
            String openedAt
    ) {
        return tradeRepository.saveAndFlush(new Trade(
                user, account, strategy, nextTradeNumber(account.getId()), instrument, assetClass, side,
                new BigDecimal(entryPrice), new BigDecimal(quantity),
                null, null, new BigDecimal(fees), new BigDecimal(swapFee),
                plannedRisk != null ? new BigDecimal(plannedRisk) : null,
                Instant.parse(openedAt), null
        ));
    }

    private long nextTradeNumber(UUID accountId) {
        return tradeNumberSeq.computeIfAbsent(accountId, ignored -> new AtomicLong(0)).incrementAndGet();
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
