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
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class DashboardTradePnlCurveIntegrationTest {

    private static final String ENDPOINT = "/api/v1/dashboard/trade-pnl-curve";
    private static final String EMAIL_SUFFIX = "@trade-pnl-curve-test.local";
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
                "DELETE FROM trades WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%" + EMAIL_SUFFIX + "')"
        );
        jdbcTemplate.update(
                "DELETE FROM trading_accounts WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%" + EMAIL_SUFFIX + "')"
        );
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%" + EMAIL_SUFFIX + "'");
    }

    @Test
    void returnsIndividualClosedTradesFilteredByUserAccountStatusAndDateRangeWithDirectNetPnl() throws Exception {
        User user = createUser("owner" + EMAIL_SUFFIX);
        User otherUser = createUser("other" + EMAIL_SUFFIX);

        TradingAccount selectedAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Primary Live", "IBKR", TradingAccountType.LIVE, "USD", new BigDecimal("25000.0000")
        ));
        TradingAccount secondAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Second Paper", "IBKR", TradingAccountType.PAPER, "EUR", new BigDecimal("10000.0000")
        ));
        TradingAccount foreignAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                otherUser, "Foreign Account", "Broker", TradingAccountType.LIVE, "USD", new BigDecimal("50000.0000")
        ));

        // Prior closed trade before range -> EXCLUDED
        saveClosedTrade(user, selectedAccount, "PRIOR",
                "2026-11-30T22:00:00Z", "2026-11-30T23:59:59Z",
                "505.0000", "5.0000", "0.0000");

        // Same user, different account -> EXCLUDED
        saveClosedTrade(user, secondAccount, "OTHER_ACC",
                "2026-12-02T10:00:00Z", "2026-12-02T12:00:00Z",
                "777.0000", "0.0000", "0.0000");

        // Different user's trade -> NEVER leaks
        saveClosedTrade(otherUser, foreignAccount, "FOREIGN_LEAK",
                "2026-12-02T10:00:00Z", "2026-12-02T12:00:00Z",
                "99999.0000", "0.0000", "0.0000");

        // OPEN trade in range (null net_pnl and null closed_at) -> EXCLUDED
        saveOpenTrade(user, selectedAccount, "OPEN_NULL_PNL", "2026-12-03T10:00:00Z");

        // Exactly at exclusive upper bound (2027-01-01T00:00:00Z) -> EXCLUDED
        saveClosedTrade(user, selectedAccount, "UPPER_BOUND",
                "2026-12-31T23:00:00Z", "2027-01-01T00:00:00Z",
                "900.0000", "0.0000", "0.0000");

        // In-range CLOSED trades inserted out of chronological order
        // Trade 3: positive net_pnl with swap credit (gross=612, fees=2, swapFee=-1 -> net=611)
        Trade t3 = saveClosedTrade(user, selectedAccount, "GBPUSD",
                "2026-12-05T09:00:00Z", "2026-12-05T16:45:00Z",
                "612.0000", "2.0000", "-1.0000");
        // Trade 1: exactly at inclusive lower bound (2026-12-01T00:00:00Z), negative net_pnl
        Trade t1 = saveClosedTrade(user, selectedAccount, "EURUSD",
                "2026-12-01T00:00:00Z", "2026-12-01T00:00:00Z",
                "-12.0000", "3.0000", "0.0000");
        // Trade 2: break-even net_pnl (0.0000)
        Trade t2 = saveClosedTrade(user, selectedAccount, "AAPL",
                "2026-12-03T14:00:00Z", "2026-12-03T15:30:00Z",
                "4.0000", "4.0000", "0.0000");
        // Trade 4: same day as t3, later timestamp -> MUST remain separate (NOT aggregated daily)
        Trade t4 = saveClosedTrade(user, selectedAccount, "MSFT",
                "2026-12-05T17:00:00Z", "2026-12-05T18:00:00Z",
                "-178.0000", "2.5000", "0.0000");

        String token = jwtService.generateAccessToken(user);
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", selectedAccount.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "UTC")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .param("userId", otherUser.getId().toString()) // must be ignored
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(selectedAccount.getId().toString()))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.period.dateRange").value("CUSTOM"))
                .andExpect(jsonPath("$.period.timezone").value("UTC"))
                .andExpect(jsonPath("$.period.from").value("2026-12-01T00:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2027-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.trades.length()").value(4))
                .andExpect(jsonPath("$.trades[0].id").value(t1.getId().toString()))
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(t1.getTradeNumber().intValue()))
                .andExpect(jsonPath("$.trades[0].instrument").value("EURUSD"))
                .andExpect(jsonPath("$.trades[0].netPnl").value("-15.0000"))
                .andExpect(jsonPath("$.trades[0].closedAt").value("2026-12-01T00:00:00Z"))
                .andExpect(jsonPath("$.trades[1].id").value(t2.getId().toString()))
                .andExpect(jsonPath("$.trades[1].tradeNumber").value(t2.getTradeNumber().intValue()))
                .andExpect(jsonPath("$.trades[1].instrument").value("AAPL"))
                .andExpect(jsonPath("$.trades[1].netPnl").value("0.0000"))
                .andExpect(jsonPath("$.trades[1].closedAt").value("2026-12-03T15:30:00Z"))
                .andExpect(jsonPath("$.trades[2].id").value(t3.getId().toString()))
                .andExpect(jsonPath("$.trades[2].tradeNumber").value(t3.getTradeNumber().intValue()))
                .andExpect(jsonPath("$.trades[2].instrument").value("GBPUSD"))
                .andExpect(jsonPath("$.trades[2].netPnl").value("611.0000"))
                .andExpect(jsonPath("$.trades[2].closedAt").value("2026-12-05T16:45:00Z"))
                .andExpect(jsonPath("$.trades[3].id").value(t4.getId().toString()))
                .andExpect(jsonPath("$.trades[3].tradeNumber").value(t4.getTradeNumber().intValue()))
                .andExpect(jsonPath("$.trades[3].instrument").value("MSFT"))
                .andExpect(jsonPath("$.trades[3].netPnl").value("-180.5000"))
                .andExpect(jsonPath("$.trades[3].closedAt").value("2026-12-05T18:00:00Z"))
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertEquals(4, root.size());
        assertTrue(root.has("accountId"));
        assertTrue(root.has("currency"));
        assertTrue(root.has("period"));
        assertFalse(root.get("period").has("allTime"));
        assertTrue(root.has("trades"));
        assertFalse(root.has("startingBalance"));
        assertFalse(root.has("endingBalance"));
        assertFalse(root.has("points"));

        JsonNode firstTrade = root.get("trades").get(0);
        assertEquals(5, firstTrade.size());
        assertFalse(firstTrade.has("symbol"));
        assertTrue(firstTrade.get("tradeNumber").isIntegralNumber());
        assertTrue(firstTrade.get("instrument").isString());
        assertTrue(firstTrade.get("netPnl").isString());
        assertTrue(firstTrade.get("closedAt").isString());
    }

    @Test
    void excludesNullNetPnlTradesIncludesUndatedClosedTradesInAllTimeAndSortsDeterministically() throws Exception {
        User user = createUser("sort" + EMAIL_SUFFIX);
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Sort Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));

        // OPEN trade with null net_pnl and null closed_at -> EXCLUDED
        saveOpenTrade(user, account, "NULL_PNL_OPEN", "2026-12-01T10:00:00Z");

        // CLOSED trade with NULL net_pnl and NULL closed_at -> EXCLUDED
        Trade closedNullPnl = new Trade(
                user, account, null, nextTradeNumber(account.getId()), "CLOSED_NULL_PNL",
                AssetClass.FOREX, TradeSide.BUY, null, BigDecimal.ONE,
                null, null, null, null, null, null, null
        );
        closedNullPnl.closeWithManualMetrics(null, null, null, null, null);
        tradeRepository.saveAndFlush(closedNullPnl);

        String sameCloseTime = "2026-12-01T10:30:00Z";
        Trade a = saveClosedTrade(user, account, "SYM_A",
                "2026-12-01T09:00:00Z", sameCloseTime, "10.0000", "0.0000", "0.0000");
        Trade b = saveClosedTrade(user, account, "SYM_B",
                "2026-12-01T09:05:00Z", sameCloseTime, "20.0000", "0.0000", "0.0000");
        Trade c = saveClosedTrade(user, account, "SYM_C",
                "2026-12-01T09:10:00Z", sameCloseTime, "-30.0000", "0.0000", "0.0000");

        // CLOSED trades with NULL closedAt and non-null netPnl (including explicit 0.0000) -> INCLUDED in ALL_TIME after dated trades
        Trade datelessLoss = saveUndatedClosedTradeWithNetPnl(user, account, "DATELESS_LOSS", "-18.5000");
        Trade datelessZero = saveUndatedClosedTradeWithNetPnl(user, account, "DATELESS_ZERO", "0.0000");

        List<UUID> expectedIds = List.of(
                a.getId(), b.getId(), c.getId(), datelessLoss.getId(), datelessZero.getId()
        );

        String token = jwtService.generateAccessToken(user);
        MvcResult result = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades.length()").value(5))
                .andReturn();

        JsonNode trades = objectMapper.readTree(result.getResponse().getContentAsString()).get("trades");
        List<UUID> actualIds = List.of(
                UUID.fromString(trades.get(0).get("id").asString()),
                UUID.fromString(trades.get(1).get("id").asString()),
                UUID.fromString(trades.get(2).get("id").asString()),
                UUID.fromString(trades.get(3).get("id").asString()),
                UUID.fromString(trades.get(4).get("id").asString())
        );

        assertEquals(expectedIds, actualIds);
        assertTrue(trades.get(3).get("closedAt").isNull());
        assertEquals("-18.5000", trades.get(3).get("netPnl").asString());
        assertTrue(trades.get(4).get("closedAt").isNull());
        assertEquals("0.0000", trades.get(4).get("netPnl").asString());

        // Bounded date range still excludes undated closed trades
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades.length()").value(3));
    }

    @Test
    void respectsTimezoneAndDstBoundariesWhenFilteringClosedTrades() throws Exception {
        User user = createUser("tz" + EMAIL_SUFFIX);
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "TZ Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));

        // 2026-03-08 is DST spring-forward in America/New_York (EST -05:00 -> EDT -04:00)
        // 2026-03-08T04:30:00Z = 2026-03-07 23:30 EST -> excluded for 2026-03-08 NY, included for 2026-03-08 UTC
        Trade preSpring = saveClosedTrade(user, account, "PRE_SPRING",
                "2026-03-08T04:00:00Z", "2026-03-08T04:30:00Z", "100.0000", "0.0000", "0.0000");
        // 2026-03-08T05:30:00Z = 2026-03-08 01:30 EST -> included for 2026-03-08 NY & UTC
        Trade springStart = saveClosedTrade(user, account, "SPRING_START",
                "2026-03-08T05:00:00Z", "2026-03-08T05:30:00Z", "200.0000", "0.0000", "0.0000");
        // 2026-03-09T03:30:00Z = 2026-03-08 23:30 EDT -> included for 2026-03-08 NY, excluded for 2026-03-08 UTC
        Trade springEnd = saveClosedTrade(user, account, "SPRING_END",
                "2026-03-09T03:00:00Z", "2026-03-09T03:30:00Z", "50.0000", "0.0000", "0.0000");
        // 2026-03-09T04:00:00Z = 2026-03-09 00:00 EDT -> exact exclusive upper bound for NY -> excluded
        saveClosedTrade(user, account, "NEXT_DAY_BOUNDARY",
                "2026-03-09T03:45:00Z", "2026-03-09T04:00:00Z", "-40.0000", "0.0000", "0.0000");

        String token = jwtService.generateAccessToken(user);

        // America/New_York 2026-03-08 covers [2026-03-08T05:00:00Z, 2026-03-09T04:00:00Z)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "America/New_York")
                        .param("fromDate", "2026-03-08")
                        .param("toDate", "2026-03-08")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.dateRange").value("CUSTOM"))
                .andExpect(jsonPath("$.period.timezone").value("America/New_York"))
                .andExpect(jsonPath("$.period.from").value("2026-03-08T05:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2026-03-09T04:00:00Z"))
                .andExpect(jsonPath("$.trades.length()").value(2))
                .andExpect(jsonPath("$.trades[0].id").value(springStart.getId().toString()))
                .andExpect(jsonPath("$.trades[0].netPnl").value("200.0000"))
                .andExpect(jsonPath("$.trades[1].id").value(springEnd.getId().toString()))
                .andExpect(jsonPath("$.trades[1].netPnl").value("50.0000"));

        // UTC 2026-03-08 covers [2026-03-08T00:00:00Z, 2026-03-09T00:00:00Z)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "UTC")
                        .param("fromDate", "2026-03-08")
                        .param("toDate", "2026-03-08")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.from").value("2026-03-08T00:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2026-03-09T00:00:00Z"))
                .andExpect(jsonPath("$.trades.length()").value(2))
                .andExpect(jsonPath("$.trades[0].id").value(preSpring.getId().toString()))
                .andExpect(jsonPath("$.trades[0].netPnl").value("100.0000"))
                .andExpect(jsonPath("$.trades[1].id").value(springStart.getId().toString()))
                .andExpect(jsonPath("$.trades[1].netPnl").value("200.0000"));
    }

    @Test
    void returnsEmptyTradesArrayForEmptyAccountAndOutOfRangePeriod() throws Exception {
        User user = createUser("empty" + EMAIL_SUFFIX);
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Empty", null, TradingAccountType.PAPER, "EUR", new BigDecimal("10000.0000")
        ));
        String token = jwtService.generateAccessToken(user);

        // Empty account (ALL_TIME)
        MvcResult emptyResult = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(account.getId().toString()))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.period.dateRange").value("ALL_TIME"))
                .andExpect(jsonPath("$.period.timezone").value("UTC"))
                .andExpect(jsonPath("$.trades").isArray())
                .andExpect(jsonPath("$.trades.length()").value(0))
                .andReturn();
        JsonNode emptyPeriod = objectMapper.readTree(emptyResult.getResponse().getContentAsString()).get("period");
        assertTrue(emptyPeriod.get("from").isNull());
        assertTrue(emptyPeriod.get("to").isNull());

        // Omitting dateRange and timezone defaults to TODAY and UTC
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.dateRange").value("TODAY"))
                .andExpect(jsonPath("$.period.timezone").value("UTC"))
                .andExpect(jsonPath("$.trades").isArray())
                .andExpect(jsonPath("$.trades.length()").value(0));

        // Trade exists outside requested CUSTOM window
        saveClosedTrade(user, account, "OLD",
                "2026-01-10T10:00:00Z", "2026-01-10T12:00:00Z", "250.0000", "0.0000", "0.0000");

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades").isArray())
                .andExpect(jsonPath("$.trades.length()").value(0));
    }

    @Test
    void handlesArchivedAccountAndEnforces401400404ErrorCodes() throws Exception {
        User userA = createUser("sec-a" + EMAIL_SUFFIX);
        User userB = createUser("sec-b" + EMAIL_SUFFIX);

        TradingAccount archivedA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "Archived", null, TradingAccountType.FUNDED, "USD", new BigDecimal("5000.0000")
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

        // Foreign account owned by another user -> 404
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        // Non-existent account -> 404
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
                        .param("accountId", "bad-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .param("fromDate", "2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("timezone", "Invalid/Zone")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("dateRange", "INVALID_RANGE")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
    }

    @Test
    @SuppressWarnings("unchecked")
    void openApiDocumentsTradePnlCurveEndpointWithoutRemovingPnlCurve() throws Exception {
        MvcResult result = mockMvc.perform(get("/docs/trade-journal-backend.yaml"))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, Object> spec = new Yaml().load(result.getResponse().getContentAsString());
        Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
        assertNotNull(paths);
        assertTrue(paths.containsKey("/api/v1/dashboard/pnl-curve"));
        assertTrue(paths.containsKey("/api/v1/dashboard/trade-pnl-curve"));

        Map<String, Object> components = (Map<String, Object>) spec.get("components");
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        assertTrue(schemas.containsKey("PnlCurveResponse"));
        assertTrue(schemas.containsKey("PnlCurvePoint"));
        assertTrue(schemas.containsKey("TradePnlCurveResponse"));
        assertTrue(schemas.containsKey("TradePnlCurveItem"));

        Map<String, Object> tradePnlCurveResponse = (Map<String, Object>) schemas.get("TradePnlCurveResponse");
        List<String> requiredFields = (List<String>) tradePnlCurveResponse.get("required");
        assertTrue(requiredFields.containsAll(List.of("accountId", "currency", "period", "trades")));
    }

    private User createUser(String email) {
        return userRepository.saveAndFlush(new User(
                "TradeCurve",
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
                user, account, null, nextTradeNumber(account.getId()), instrument, AssetClass.FOREX, TradeSide.BUY,
                entry, BigDecimal.ONE, null, null, new BigDecimal(fees), new BigDecimal(swapFee), null,
                Instant.parse(openedAt), null
        );
        trade.close(exit, Instant.parse(closedAt));
        return tradeRepository.saveAndFlush(trade);
    }

    private Trade saveUndatedClosedTradeWithNetPnl(
            User user,
            TradingAccount account,
            String instrument,
            String netPnl
    ) {
        Trade trade = new Trade(
                user, account, null, nextTradeNumber(account.getId()), instrument, AssetClass.FOREX, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null,
                null, null
        );
        trade.closeWithManualMetrics(null, null, null, new BigDecimal(netPnl), null);
        return tradeRepository.saveAndFlush(trade);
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
