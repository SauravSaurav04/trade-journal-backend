package com.selfedge.integration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeDirection;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.TradingAccountType;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.repository.TradeRepository;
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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class DashboardSummaryIntegrationTest {

    private static final String ENDPOINT = "/api/v1/dashboard/summary";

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
                "DELETE FROM trades WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@dashboard-summary-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM trading_accounts WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@dashboard-summary-test.local')"
        );
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@dashboard-summary-test.local'");
    }

    @Test
    void calculatesFullSummaryMetricsWithExactContractFormattingAndNoDoubleCounting() throws Exception {
        User user = createUser("metrics@dashboard-summary-test.local");
        User otherUser = createUser("other@dashboard-summary-test.local");

        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "IBKR Live", "IBKR", TradingAccountType.LIVE, "USD", new BigDecimal("25000.0000")
        ));
        TradingAccount otherAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                otherUser, "Other Account", "Broker", TradingAccountType.LIVE, "EUR", new BigDecimal("50000.0000")
        ));

        // Prior closed trade (before 2026-12-01) -> adds +500.0000 to startingBalance (25500.0000)
        saveClosedTrade(user, account, "PRIOR",
                "2026-11-20T10:00:00Z", "2026-11-20T12:00:00Z",
                "505.0000", "500.0000", "5.0000", "1.00000000");

        // Another user's closed trade in range -> must NEVER leak
        saveClosedTrade(otherUser, otherAccount, "LEAK",
                "2026-12-05T10:00:00Z", "2026-12-05T11:00:00Z",
                "99999.0000", "99999.0000", "0.0000", "1.00000000");

        // In-range closed trades for CUSTOM 2026-12-01..2026-12-31 UTC:
        // 1. WIN (non-1 FX conversion rate to verify rate is NOT applied twice): gross=1010, fees=10, net=1000
        saveClosedTrade(user, account, "EUR/USD",
                "2026-12-01T00:00:00Z", "2026-12-01T00:00:00Z", // exactly at inclusive from
                "1010.0000", "1000.0000", "10.0000", "1.10000000");
        // 2. LOSS (intraday dip after #1): equity 26500 -> 26000 (dd 500)
        saveClosedTrade(user, account, "AAPL",
                "2026-12-02T14:00:00Z", "2026-12-02T15:00:00Z",
                "-495.0000", "-500.0000", "5.0000", "1.00000000");
        // 3. WIN (recovers on same day!): equity 26000 -> 27200 (new peak 27200)
        saveClosedTrade(user, account, "MSFT",
                "2026-12-02T16:00:00Z", "2026-12-02T17:00:00Z",
                "1205.0000", "1200.0000", "5.0000", "1.00000000");
        // 4. BREAKEVEN: net=0, fees=2.5000
        saveClosedTrade(user, account, "SPY",
                "2026-12-03T10:00:00Z", "2026-12-03T11:00:00Z",
                "2.5000", "0.0000", "2.5000", "1.00000000");

        // Trade closing exactly at exclusive upper bound (2027-01-01T00:00:00Z) -> must be EXCLUDED
        saveClosedTrade(user, account, "BOUNDARY",
                "2026-12-31T23:00:00Z", "2027-01-01T00:00:00Z",
                "900.0000", "900.0000", "0.0000", "1.00000000");

        // Open trade outside date range -> MUST still count in openTradesCount (independent of range)
        saveOpenTrade(user, account, "NVDA", "2025-05-01T10:00:00Z");

        // Verify math:
        // startingBalance = 25000 + 500 = 25500.0000
        // closed in range = 4 (wins=2, losses=1, breakEven=1)
        // grossProfit = 1000 + 1200 = 2200.0000, grossLoss = 500.0000
        // netPnl = 1700.0000, grossPnl = 1010 - 495 + 1205 + 2.5 = 1722.5000, totalFees = 22.5000
        // endingBalance = 25500 + 1700 = 27200.0000
        // winRate = 2 / 4 * 100 = 50.00
        // avgWin = 1100, avgLoss = 500 -> riskRewardRatio = 2.20
        // profitFactor = 2200 / 500 = 4.40 (infinite=false)
        // expectancy = 1700 / 4 = 425.0000
        // returnPercent = 1700 / 25500 * 100 = 6.6666... -> 6.67
        // trade-level equity: 25500 -> 26500 (peak 26500, dd 0) -> 26000 (peak 26500, dd 500, 1.8867...% -> 1.89)
        //   -> 27200 (peak 27200, dd 0) -> 27200 (peak 27200, dd 0)
        // maxDrawdownAmount = 500.0000, maxDrawdownPercent = 1.89

        String token = jwtService.generateAccessToken(user);
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "UTC")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .param("userId", otherUser.getId().toString()) // must be ignored
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(account.getId().toString()))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.period.dateRange").value("CUSTOM"))
                .andExpect(jsonPath("$.period.timezone").value("UTC"))
                .andExpect(jsonPath("$.period.from").value("2026-12-01T00:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2027-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.netPnl").value("1700.0000"))
                .andExpect(jsonPath("$.grossPnl").value("1722.5000"))
                .andExpect(jsonPath("$.totalFees").value("22.5000"))
                .andExpect(jsonPath("$.winRate").value("50.00"))
                .andExpect(jsonPath("$.riskRewardRatio").value("2.20"))
                .andExpect(jsonPath("$.profitFactor").value("4.40"))
                .andExpect(jsonPath("$.profitFactorInfinite").value(false))
                .andExpect(jsonPath("$.totalClosedTrades").value(4))
                .andExpect(jsonPath("$.openTradesCount").value(1))
                .andExpect(jsonPath("$.performance.startingBalance").value("25500.0000"))
                .andExpect(jsonPath("$.performance.endingBalance").value("27200.0000"))
                .andExpect(jsonPath("$.performance.expectancy").value("425.0000"))
                .andExpect(jsonPath("$.performance.returnPercent").value("6.67"))
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("500.0000"))
                .andExpect(jsonPath("$.performance.maxDrawdownPercent").value("1.89"))
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertTrue(root.get("netPnl").isString());
        assertTrue(root.get("winRate").isString());
        assertTrue(root.get("riskRewardRatio").isString());
        assertTrue(root.get("profitFactor").isString());
        assertTrue(root.get("performance").get("startingBalance").isString());
        assertTrue(root.get("performance").get("returnPercent").isString());
        assertTrue(root.get("performance").get("maxDrawdownAmount").isString());
        assertTrue(root.get("performance").get("maxDrawdownPercent").isString());
    }

    @Test
    void returnsExpectedZeroAndNullMetricsForEmptyAccountAndAllTime() throws Exception {
        User user = createUser("empty@dashboard-summary-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Empty Paper", null, TradingAccountType.PAPER, "USD", new BigDecimal("10000.0000")
        ));
        saveOpenTrade(user, account, "TSLA", "2026-12-10T10:00:00Z");

        String token = jwtService.generateAccessToken(user);
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netPnl").value("0.0000"))
                .andExpect(jsonPath("$.grossPnl").value("0.0000"))
                .andExpect(jsonPath("$.totalFees").value("0.0000"))
                .andExpect(jsonPath("$.profitFactorInfinite").value(false))
                .andExpect(jsonPath("$.totalClosedTrades").value(0))
                .andExpect(jsonPath("$.openTradesCount").value(1))
                .andExpect(jsonPath("$.performance.startingBalance").value("10000.0000"))
                .andExpect(jsonPath("$.performance.endingBalance").value("10000.0000"))
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("0.0000"))
                .andExpect(jsonPath("$.performance.maxDrawdownPercent").value("0.00"))
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertFalse(root.get("period").has("allTime"), "period must not expose non-contract allTime property");
        assertTrue(root.get("period").get("from").isNull());
        assertTrue(root.get("period").get("to").isNull());
        assertTrue(root.get("winRate").isNull());
        assertTrue(root.get("riskRewardRatio").isNull());
        assertTrue(root.get("profitFactor").isNull());
        assertTrue(root.get("performance").get("expectancy").isNull());
        assertTrue(root.get("performance").get("returnPercent").isNull() == false);
        assertEquals("0.00", root.get("performance").get("returnPercent").asString());
    }

    @Test
    void handlesInfiniteProfitFactorZeroStartingBalanceAndLosingFirstTradeDrawdown() throws Exception {
        User user = createUser("edge@dashboard-summary-test.local");

        // Case 1: Wins only -> profitFactor null, profitFactorInfinite true, drawdown 0
        TradingAccount winOnly = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Win Only", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        saveClosedTrade(user, winOnly, "WIN1",
                "2026-12-01T10:00:00Z", "2026-12-01T12:00:00Z",
                "300.0000", "295.0000", "5.0000", "1.00000000");

        String token = jwtService.generateAccessToken(user);
        MvcResult winOnlyRes = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", winOnly.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profitFactorInfinite").value(true))
                .andExpect(jsonPath("$.winRate").value("100.00"))
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("0.0000"))
                .andExpect(jsonPath("$.performance.maxDrawdownPercent").value("0.00"))
                .andReturn();
        JsonNode winOnlyJson = objectMapper.readTree(winOnlyRes.getResponse().getContentAsString());
        assertTrue(winOnlyJson.get("profitFactor").isNull());
        assertTrue(winOnlyJson.get("riskRewardRatio").isNull());

        // Case 2: Zero starting balance + losing first trade -> returnPercent null, maxDrawdownPercent null
        TradingAccount zeroBal = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Zero Balance", null, TradingAccountType.BACKTEST, "USD", BigDecimal.ZERO
        ));
        saveClosedTrade(user, zeroBal, "LOSS1",
                "2026-12-01T10:00:00Z", "2026-12-01T12:00:00Z",
                "-200.0000", "-200.0000", "0.0000", "1.00000000");

        MvcResult zeroRes = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", zeroBal.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profitFactorInfinite").value(false))
                .andExpect(jsonPath("$.winRate").value("0.00"))
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("200.0000"))
                .andReturn();
        JsonNode zeroJson = objectMapper.readTree(zeroRes.getResponse().getContentAsString());
        assertEquals("0.00", zeroJson.get("profitFactor").asString());
        assertTrue(zeroJson.get("performance").get("returnPercent").isNull());
        assertTrue(zeroJson.get("performance").get("maxDrawdownPercent").isNull());

        // Case 3: Positive starting balance + losing first trade -> draws down from startingBalance
        TradingAccount firstLoss = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "First Loss", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        saveClosedTrade(user, firstLoss, "FIRSTLOSS",
                "2026-12-01T10:00:00Z", "2026-12-01T12:00:00Z",
                "-500.0000", "-500.0000", "0.0000", "1.00000000");

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", firstLoss.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("500.0000"))
                .andExpect(jsonPath("$.performance.maxDrawdownPercent").value("5.00"));
    }

    @Test
    void respectsTimezoneBoundariesOnCustomDateRange() throws Exception {
        User user = createUser("tz@dashboard-summary-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "TZ Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));

        // 2026-12-01T02:00:00Z is 2026-11-30 21:00 EST (America/New_York) -> BEFORE 2026-12-01 local!
        saveClosedTrade(user, account, "PREV_LOCAL_DAY",
                "2026-12-01T01:00:00Z", "2026-12-01T02:00:00Z",
                "400.0000", "400.0000", "0.0000", "1.00000000");
        // 2026-12-01T06:00:00Z is 2026-12-01 01:00 EST -> INSIDE 2026-12-01 local!
        saveClosedTrade(user, account, "SAME_LOCAL_DAY",
                "2026-12-01T05:30:00Z", "2026-12-01T06:00:00Z",
                "150.0000", "150.0000", "0.0000", "1.00000000");

        String token = jwtService.generateAccessToken(user);
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "America/New_York")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.timezone").value("America/New_York"))
                .andExpect(jsonPath("$.period.from").value("2026-12-01T05:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2026-12-02T05:00:00Z"))
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.netPnl").value("150.0000"))
                .andExpect(jsonPath("$.performance.startingBalance").value("10400.0000"))
                .andExpect(jsonPath("$.performance.endingBalance").value("10550.0000"));
    }

    @Test
    void allowsViewingArchivedAccountAndEnforces401400404ErrorCodes() throws Exception {
        User userA = createUser("sec-a@dashboard-summary-test.local");
        User userB = createUser("sec-b@dashboard-summary-test.local");

        TradingAccount archivedA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "Archived", null, TradingAccountType.FUNDED, "USD", new BigDecimal("25000.0000")
        ));
        archivedA.archive();
        tradingAccountRepository.saveAndFlush(archivedA);

        String tokenA = jwtService.generateAccessToken(userA);
        String tokenB = jwtService.generateAccessToken(userB);

        // Archived account owned by user A remains readable
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(archivedA.getId().toString()));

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
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString()))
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

        // Missing / malformed parameters -> 400
        mockMvc.perform(get(ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", "not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("timezone", "Bad/Timezone")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
    }

    private User createUser(String email) {
        return userRepository.saveAndFlush(new User(
                "Dash",
                "Tester",
                email,
                "$2a$10$testhashvalue000000000000000000000000000000000000000",
                UserRole.USER,
                Instant.parse("2026-01-01T00:00:00Z"),
                "1.0"
        ));
    }

    private void saveClosedTrade(
            User user,
            TradingAccount account,
            String symbol,
            String openedAt,
            String closedAt,
            String grossPnl,
            String netPnl,
            String fees,
            String conversionRate
    ) {
        Trade trade = new Trade(
                user, account, null, symbol, AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("100.00"), new BigDecimal("10.00"), BigDecimal.ONE,
                account.getCurrency(), new BigDecimal(conversionRate),
                null, null, new BigDecimal(fees), null,
                Instant.parse(openedAt), null
        );
        trade.close(
                new BigDecimal("110.00"),
                Instant.parse(closedAt),
                new BigDecimal(grossPnl),
                new BigDecimal(netPnl),
                null
        );
        tradeRepository.saveAndFlush(trade);
    }

    private void saveOpenTrade(User user, TradingAccount account, String symbol, String openedAt) {
        tradeRepository.saveAndFlush(new Trade(
                user, account, null, symbol, AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("100.00"), BigDecimal.ONE, BigDecimal.ONE,
                account.getCurrency(), BigDecimal.ONE,
                null, null, BigDecimal.ZERO, null,
                Instant.parse(openedAt), null
        ));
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
