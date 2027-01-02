package com.selfedge.integration;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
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
class DashboardSummaryIntegrationTest {

    private static final String ENDPOINT = "/api/v1/dashboard/summary";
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
                "505.0000", "5.0000", "0.0000");

        // Another user's closed trade in range -> must NEVER leak
        saveClosedTrade(otherUser, otherAccount, "LEAK",
                "2026-12-05T10:00:00Z", "2026-12-05T11:00:00Z",
                "99999.0000", "0.0000", "0.0000");

        // In-range closed trades for CUSTOM 2026-12-01..2026-12-31 UTC:
        // 1. WIN with positive swapFee (charge): gross=1015, fees=10, swapFee=5 -> net=1000
        saveClosedTrade(user, account, "EUR/USD",
                "2026-12-01T00:00:00Z", "2026-12-01T00:00:00Z", // exactly at inclusive from
                "1015.0000", "10.0000", "5.0000");
        // 2. LOSS (intraday dip after #1): equity 26500 -> 26000 (dd 500)
        saveClosedTrade(user, account, "AAPL",
                "2026-12-02T14:00:00Z", "2026-12-02T15:00:00Z",
                "-495.0000", "5.0000", "0.0000");
        // 3. WIN with negative swapFee (credit): gross=1203, fees=5, swapFee=-2 -> net=1200
        saveClosedTrade(user, account, "MSFT",
                "2026-12-02T16:00:00Z", "2026-12-02T17:00:00Z",
                "1203.0000", "5.0000", "-2.0000");
        // 4. BREAKEVEN: gross=2.5000, fees=2.5000, swapFee=0 -> net=0
        saveClosedTrade(user, account, "SPY",
                "2026-12-03T10:00:00Z", "2026-12-03T11:00:00Z",
                "2.5000", "2.5000", "0.0000");

        // Trade closing exactly at exclusive upper bound (2027-01-01T00:00:00Z) -> must be EXCLUDED
        saveClosedTrade(user, account, "BOUNDARY",
                "2026-12-31T23:00:00Z", "2027-01-01T00:00:00Z",
                "900.0000", "0.0000", "0.0000");

        // Open trade outside date range -> MUST be EXCLUDED from bounded openTradesCount
        saveOpenTrade(user, account, "NVDA", "2025-05-01T10:00:00Z");
        // Open trade inside date range -> MUST be INCLUDED in bounded openTradesCount
        saveOpenTrade(user, account, "AMD", "2026-12-10T10:00:00Z");

        // Verify math:
        // startingBalance = 25000 + 500 = 25500.0000
        // closed in range = 4 (wins=2, losses=1, breakEven=1)
        // grossProfit = 1000 + 1200 = 2200.0000, grossLoss = 500.0000
        // grossPnl = 1015 - 495 + 1203 + 2.5 = 1725.5000
        // totalFees = 22.5000, totalSwapFees = 5.0000 + (-2.0000) = 3.0000
        // netPnl = 1700.0000 (1725.5000 - 22.5000 - 3.0000; NOT double-subtracted)
        // endingBalance = 25500 + 1700 = 27200.0000
        // winRate = 2 / 4 * 100 = 50.00
        // avgWin = 1100, avgLoss = 500 -> riskRewardRatio = 2.20
        // profitFactor = 2200 / 500 = 4.40 (infinite=false)
        // expectancy = 1700 / 4 = 425.0000
        // returnPercent = 1700 / 25500 * 100 = 6.6666... -> 6.67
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
                .andExpect(jsonPath("$.grossPnl").value("1725.5000"))
                .andExpect(jsonPath("$.totalFees").value("22.5000"))
                .andExpect(jsonPath("$.totalSwapFees").value("3.0000"))
                .andExpect(jsonPath("$.winRate").value("50.00"))
                .andExpect(jsonPath("$.riskRewardRatio").value("2.20"))
                .andExpect(jsonPath("$.profitFactor").value("4.40"))
                .andExpect(jsonPath("$.profitFactorInfinite").value(false))
                .andExpect(jsonPath("$.totalTrades").value(5))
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
        assertTrue(root.get("totalFees").isString());
        assertTrue(root.get("totalSwapFees").isString());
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
                .andExpect(jsonPath("$.totalSwapFees").value("0.0000"))
                .andExpect(jsonPath("$.profitFactorInfinite").value(false))
                .andExpect(jsonPath("$.totalTrades").value(1))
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
                "300.0000", "5.0000", "0.0000");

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
                "-200.0000", "0.0000", "0.0000");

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
                "-500.0000", "0.0000", "0.0000");

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", firstLoss.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("500.0000"))
                .andExpect(jsonPath("$.performance.maxDrawdownPercent").value("5.00"));

        // Case 4: Net negative totalSwapFees (net swap credit) aggregated independently from totalFees
        // Trade A: gross=120, fees=3.0000, swapFee=-4.5000 -> net=121.5000
        // Trade B: gross=80, fees=2.0000, swapFee=1.0000 -> net=77.0000
        // Totals: grossPnl=200.0000, totalFees=5.0000, totalSwapFees=-3.5000, netPnl=198.5000
        TradingAccount swapCredit = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Swap Credit", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        saveClosedTrade(user, swapCredit, "SWAPA",
                "2026-12-01T10:00:00Z", "2026-12-01T12:00:00Z",
                "120.0000", "3.0000", "-4.5000");
        saveClosedTrade(user, swapCredit, "SWAPB",
                "2026-12-02T10:00:00Z", "2026-12-02T12:00:00Z",
                "80.0000", "2.0000", "1.0000");

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", swapCredit.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grossPnl").value("200.0000"))
                .andExpect(jsonPath("$.totalFees").value("5.0000"))
                .andExpect(jsonPath("$.totalSwapFees").value("-3.5000"))
                .andExpect(jsonPath("$.netPnl").value("198.5000"));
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
                "400.0000", "0.0000", "0.0000");
        // 2026-12-01T06:00:00Z is 2026-12-01 01:00 EST -> INSIDE 2026-12-01 local!
        saveClosedTrade(user, account, "SAME_LOCAL_DAY",
                "2026-12-01T05:30:00Z", "2026-12-01T06:00:00Z",
                "150.0000", "0.0000", "0.0000");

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
                .andExpect(jsonPath("$.totalTrades").value(1))
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.openTradesCount").value(0))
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

    @Test
    void enforcesTotalTradesStatusDateFilteringAndNullPnlRules() throws Exception {
        User user = createUser("counts@dashboard-summary-test.local");
        User otherUser = createUser("counts-other@dashboard-summary-test.local");
        String token = jwtService.generateAccessToken(user);

        // Scenario 1 & 6: Mixed trades (1 OPEN, 1 CLOSED +100, 1 CLOSED NULL, 1 CLOSED -40) + cross-user/other-account isolation
        TradingAccount mixed = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Mixed USD", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        TradingAccount secondAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Second USD", null, TradingAccountType.LIVE, "USD", new BigDecimal("5000.0000")
        ));
        TradingAccount otherAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                otherUser, "Other USD", null, TradingAccountType.LIVE, "USD", new BigDecimal("5000.0000")
        ));

        saveOpenTrade(user, mixed, "OPEN1", "2026-12-10T10:00:00Z");
        saveClosedManualTrade(user, mixed, "WIN1", Instant.parse("2026-12-10T09:00:00Z"),
                Instant.parse("2026-12-10T12:00:00Z"), new BigDecimal("100.0000"));
        saveClosedManualTrade(user, mixed, "NULLPNL", Instant.parse("2026-12-11T09:00:00Z"),
                Instant.parse("2026-12-11T12:00:00Z"), null);
        saveClosedManualTrade(user, mixed, "LOSS1", Instant.parse("2026-12-12T09:00:00Z"),
                Instant.parse("2026-12-12T12:00:00Z"), new BigDecimal("-40.0000"));

        // Distractors in second account & other user (must never leak)
        saveOpenTrade(user, secondAccount, "OTHERACC", "2026-12-10T10:00:00Z");
        saveClosedManualTrade(otherUser, otherAccount, "OTHERUSER", Instant.parse("2026-12-10T09:00:00Z"),
                Instant.parse("2026-12-10T12:00:00Z"), new BigDecimal("999.0000"));

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", mixed.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTrades").value(4))
                .andExpect(jsonPath("$.totalClosedTrades").value(3))
                .andExpect(jsonPath("$.openTradesCount").value(1))
                .andExpect(jsonPath("$.netPnl").value("60.0000"))
                .andExpect(jsonPath("$.winRate").value("50.00"))
                .andExpect(jsonPath("$.performance.expectancy").value("30.0000"));

        // Scenario 2: Only OPEN trades (including one with NULL opened_at)
        TradingAccount onlyOpen = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Only Open", null, TradingAccountType.PAPER, "USD", new BigDecimal("10000.0000")
        ));
        saveOpenTrade(user, onlyOpen, "OP1", "2026-12-10T10:00:00Z");
        saveOpenTradeWithNullOpenedAt(user, onlyOpen, "OPNULL");

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", onlyOpen.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTrades").value(2))
                .andExpect(jsonPath("$.totalClosedTrades").value(0))
                .andExpect(jsonPath("$.openTradesCount").value(2))
                .andExpect(jsonPath("$.netPnl").value("0.0000"))
                .andExpect(jsonPath("$.winRate").isEmpty())
                .andExpect(jsonPath("$.performance.expectancy").isEmpty());

        // Bounded range on onlyOpen: OPNULL (NULL opened_at) must be EXCLUDED
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", onlyOpen.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "UTC")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTrades").value(1))
                .andExpect(jsonPath("$.totalClosedTrades").value(0))
                .andExpect(jsonPath("$.openTradesCount").value(1));

        // Scenario 3: Only CLOSED trades with NULL net_pnl
        TradingAccount onlyNullClosed = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Only Null Closed", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        saveClosedManualTrade(user, onlyNullClosed, "NC1", null, Instant.parse("2026-12-10T10:00:00Z"), null);
        saveClosedManualTrade(user, onlyNullClosed, "NC2", null, null, null);

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", onlyNullClosed.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTrades").value(2))
                .andExpect(jsonPath("$.totalClosedTrades").value(2))
                .andExpect(jsonPath("$.openTradesCount").value(0))
                .andExpect(jsonPath("$.netPnl").value("0.0000"))
                .andExpect(jsonPath("$.winRate").isEmpty())
                .andExpect(jsonPath("$.performance.expectancy").isEmpty());

        // Scenario 4 & 5: Bounded date range + CLOSED zero P&L + dateless OPEN/CLOSED exclusion
        TradingAccount ranged = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Ranged USD", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        // In-range OPEN (opened_at inside Dec) -> INCLUDED
        saveOpenTrade(user, ranged, "OPEN_IN", "2026-12-15T10:00:00Z");
        // Out-of-range OPEN (opened_at in Nov) -> EXCLUDED in bounded
        saveOpenTrade(user, ranged, "OPEN_OUT", "2026-11-15T10:00:00Z");
        // NULL opened_at OPEN -> EXCLUDED in bounded, INCLUDED in ALL_TIME
        saveOpenTradeWithNullOpenedAt(user, ranged, "OPEN_NULL_DATE");
        // CLOSED opened in Nov, closed in Dec with zero P&L -> INCLUDED in Dec (filtered by closed_at) as breakEven
        saveClosedManualTrade(user, ranged, "CLOSED_BE_IN",
                Instant.parse("2026-11-20T10:00:00Z"), Instant.parse("2026-12-05T10:00:00Z"), BigDecimal.ZERO);
        // CLOSED opened in Dec, closed in Jan -> EXCLUDED in Dec (filtered by closed_at, NOT opened_at)
        saveClosedManualTrade(user, ranged, "CLOSED_OUT",
                Instant.parse("2026-12-20T10:00:00Z"), Instant.parse("2027-01-05T10:00:00Z"), new BigDecimal("50.0000"));
        // CLOSED opened in Dec, NULL closed_at -> EXCLUDED in Dec, INCLUDED in ALL_TIME
        saveClosedManualTrade(user, ranged, "CLOSED_NULL_DATE",
                Instant.parse("2026-12-20T10:00:00Z"), null, new BigDecimal("25.0000"));

        // Bounded Dec 2026: totalTrades = 2 (OPEN_IN + CLOSED_BE_IN)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", ranged.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "UTC")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTrades").value(2))
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.openTradesCount").value(1))
                .andExpect(jsonPath("$.netPnl").value("0.0000"))
                .andExpect(jsonPath("$.winRate").value("0.00"))
                .andExpect(jsonPath("$.performance.expectancy").value("0.0000"));

        // Outcomes for bounded Dec 2026: CLOSED_BE_IN counts as breakEven = 1
        mockMvc.perform(get("/api/v1/dashboard/trade-outcomes")
                        .param("accountId", ranged.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "UTC")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.breakEven").value(1))
                .andExpect(jsonPath("$.breakEvenPercent").value("100.00"));

        // ALL_TIME includes all 6 trades (3 OPEN + 3 CLOSED)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", ranged.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTrades").value(6))
                .andExpect(jsonPath("$.totalClosedTrades").value(3))
                .andExpect(jsonPath("$.openTradesCount").value(3))
                .andExpect(jsonPath("$.netPnl").value("75.0000"));
    }

    private void saveOpenTradeWithNullOpenedAt(User user, TradingAccount account, String instrument) {
        tradeRepository.saveAndFlush(new Trade(
                user, account, null, nextTradeNumber(account.getId()), instrument, AssetClass.STOCK, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null
        ));
    }

    private void saveClosedManualTrade(
            User user,
            TradingAccount account,
            String instrument,
            Instant openedAt,
            Instant closedAt,
            BigDecimal netPnl
    ) {
        Trade trade = new Trade(
                user, account, null, nextTradeNumber(account.getId()), instrument, AssetClass.STOCK, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, openedAt, null
        );
        trade.closeWithManualMetrics(null, closedAt, netPnl, netPnl, null);
        tradeRepository.saveAndFlush(trade);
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
            String instrument,
            String openedAt,
            String closedAt,
            String grossPnl,
            String fees,
            String swapFee
    ) {
        BigDecimal entry = new BigDecimal("1000.00000000");
        BigDecimal exit = entry.add(new BigDecimal(grossPnl));
        Trade trade = new Trade(
                user, account, null, nextTradeNumber(account.getId()), instrument, AssetClass.STOCK, TradeSide.BUY,
                entry, BigDecimal.ONE, null, null, new BigDecimal(fees), new BigDecimal(swapFee), null,
                Instant.parse(openedAt), null
        );
        trade.close(exit, Instant.parse(closedAt));
        tradeRepository.saveAndFlush(trade);
    }

    private void saveOpenTrade(User user, TradingAccount account, String instrument, String openedAt) {
        tradeRepository.saveAndFlush(new Trade(
                user, account, null, nextTradeNumber(account.getId()), instrument, AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100.00"), BigDecimal.ONE, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null,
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
