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
class DashboardPnlCurveIntegrationTest {

    private static final String ENDPOINT = "/api/v1/dashboard/pnl-curve";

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
                "DELETE FROM trades WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@pnl-curve-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM trading_accounts WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@pnl-curve-test.local')"
        );
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@pnl-curve-test.local'");
    }

    @Test
    void aggregatesDailyCumulativePnlAndEquityWithExactBoundariesAndNoDoubleCounting() throws Exception {
        User user = createUser("curve@pnl-curve-test.local");
        User otherUser = createUser("other@pnl-curve-test.local");

        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "IBKR Live", "IBKR", TradingAccountType.LIVE, "USD", new BigDecimal("25000.0000")
        ));
        TradingAccount otherAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                otherUser, "Other Account", "Broker", TradingAccountType.LIVE, "EUR", new BigDecimal("10000.0000")
        ));

        // Prior closed trade -> adds +500.0000 to startingBalance (25500.0000)
        saveClosedTrade(user, account, "PRIOR",
                "2026-11-20T10:00:00Z", "2026-11-20T12:00:00Z",
                "505.0000", "500.0000", "5.0000", "1.00000000");

        // Another user's trade -> must NEVER leak
        saveClosedTrade(otherUser, otherAccount, "LEAK",
                "2026-12-02T10:00:00Z", "2026-12-02T11:00:00Z",
                "99999.0000", "99999.0000", "0.0000", "1.00000000");

        // 2026-12-02 (2 trades, one with non-1 FX rate to prove net_pnl is used directly)
        saveClosedTrade(user, account, "EUR/USD",
                "2026-12-02T00:00:00Z", "2026-12-02T00:00:00Z",
                "210.0000", "200.0000", "10.0000", "1.10000000");
        saveClosedTrade(user, account, "AAPL",
                "2026-12-02T14:00:00Z", "2026-12-02T15:00:00Z",
                "125.0000", "120.0000", "5.0000", "1.00000000");

        // 2026-12-03 (1 losing trade; 2026-12-04 omitted because no closed trades)
        saveClosedTrade(user, account, "MSFT",
                "2026-12-03T10:00:00Z", "2026-12-03T11:00:00Z",
                "-178.0000", "-180.5000", "2.5000", "1.00000000");

        // 2026-12-05 (1 winning trade)
        saveClosedTrade(user, account, "SPY",
                "2026-12-05T10:00:00Z", "2026-12-05T16:00:00Z",
                "612.0000", "610.0000", "2.0000", "1.00000000");

        // Exactly at exclusive upper bound (2027-01-01T00:00:00Z) -> must be EXCLUDED
        saveClosedTrade(user, account, "BOUNDARY",
                "2026-12-31T23:00:00Z", "2027-01-01T00:00:00Z",
                "900.0000", "900.0000", "0.0000", "1.00000000");

        // Open trade in range -> must be EXCLUDED
        saveOpenTrade(user, account, "NVDA", "2026-12-04T10:00:00Z");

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
                .andExpect(jsonPath("$.startingBalance").value("25500.0000"))
                .andExpect(jsonPath("$.endingBalance").value("26249.5000"))
                .andExpect(jsonPath("$.points.length()").value(3))
                .andExpect(jsonPath("$.points[0].date").value("2026-12-02"))
                .andExpect(jsonPath("$.points[0].tradeCount").value(2))
                .andExpect(jsonPath("$.points[0].dailyNetPnl").value("320.0000"))
                .andExpect(jsonPath("$.points[0].cumulativeNetPnl").value("320.0000"))
                .andExpect(jsonPath("$.points[0].equity").value("25820.0000"))
                .andExpect(jsonPath("$.points[1].date").value("2026-12-03"))
                .andExpect(jsonPath("$.points[1].tradeCount").value(1))
                .andExpect(jsonPath("$.points[1].dailyNetPnl").value("-180.5000"))
                .andExpect(jsonPath("$.points[1].cumulativeNetPnl").value("139.5000"))
                .andExpect(jsonPath("$.points[1].equity").value("25639.5000"))
                .andExpect(jsonPath("$.points[2].date").value("2026-12-05"))
                .andExpect(jsonPath("$.points[2].tradeCount").value(1))
                .andExpect(jsonPath("$.points[2].dailyNetPnl").value("610.0000"))
                .andExpect(jsonPath("$.points[2].cumulativeNetPnl").value("749.5000"))
                .andExpect(jsonPath("$.points[2].equity").value("26249.5000"))
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertFalse(root.get("period").has("allTime"));
        assertTrue(root.get("startingBalance").isString());
        assertTrue(root.get("endingBalance").isString());
        assertTrue(root.get("points").get(0).get("dailyNetPnl").isString());
        assertTrue(root.get("points").get(0).get("cumulativeNetPnl").isString());
        assertTrue(root.get("points").get(0).get("equity").isString());
    }

    @Test
    void groupsByLocalCalendarDateInRequestedTimezoneAndHandlesDstTransitions() throws Exception {
        User user = createUser("tz@pnl-curve-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "TZ Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));

        // 2026-03-08 is DST spring-forward in America/New_York (EST -05:00 -> EDT -04:00)
        // 2026-03-08T04:30:00Z = 2026-03-07 23:30 EST -> local date 2026-03-07
        saveClosedTrade(user, account, "PRE_SPRING",
                "2026-03-08T04:00:00Z", "2026-03-08T04:30:00Z",
                "100.0000", "100.0000", "0.0000", "1.00000000");
        // 2026-03-08T05:30:00Z = 2026-03-08 01:30 EST -> local date 2026-03-08
        saveClosedTrade(user, account, "SPRING_START",
                "2026-03-08T05:00:00Z", "2026-03-08T05:30:00Z",
                "200.0000", "200.0000", "0.0000", "1.00000000");
        // 2026-03-09T03:30:00Z = 2026-03-08 23:30 EDT (NOT 2026-03-09!) -> local date 2026-03-08
        saveClosedTrade(user, account, "SPRING_END",
                "2026-03-09T03:00:00Z", "2026-03-09T03:30:00Z",
                "50.0000", "50.0000", "0.0000", "1.00000000");
        // 2026-03-09T04:30:00Z = 2026-03-09 00:30 EDT -> local date 2026-03-09
        saveClosedTrade(user, account, "NEXT_DAY",
                "2026-03-09T04:00:00Z", "2026-03-09T04:30:00Z",
                "-40.0000", "-40.0000", "0.0000", "1.00000000");

        String token = jwtService.generateAccessToken(user);

        // Requesting 2026-03-08 in America/New_York -> 23h window [05:00Z, 04:00Z next day)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "America/New_York")
                        .param("fromDate", "2026-03-08")
                        .param("toDate", "2026-03-08")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.from").value("2026-03-08T05:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2026-03-09T04:00:00Z"))
                .andExpect(jsonPath("$.startingBalance").value("10100.0000"))
                .andExpect(jsonPath("$.endingBalance").value("10350.0000"))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.points[0].date").value("2026-03-08"))
                .andExpect(jsonPath("$.points[0].tradeCount").value(2))
                .andExpect(jsonPath("$.points[0].dailyNetPnl").value("250.0000"));

        // Requesting ALL_TIME in America/New_York groups across 2026-03-07, 2026-03-08, 2026-03-09
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .param("timezone", "America/New_York")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points.length()").value(3))
                .andExpect(jsonPath("$.points[0].date").value("2026-03-07"))
                .andExpect(jsonPath("$.points[0].dailyNetPnl").value("100.0000"))
                .andExpect(jsonPath("$.points[1].date").value("2026-03-08"))
                .andExpect(jsonPath("$.points[1].tradeCount").value(2))
                .andExpect(jsonPath("$.points[1].dailyNetPnl").value("250.0000"))
                .andExpect(jsonPath("$.points[1].cumulativeNetPnl").value("350.0000"))
                .andExpect(jsonPath("$.points[2].date").value("2026-03-09"))
                .andExpect(jsonPath("$.points[2].dailyNetPnl").value("-40.0000"))
                .andExpect(jsonPath("$.points[2].cumulativeNetPnl").value("310.0000"))
                .andExpect(jsonPath("$.points[2].equity").value("10310.0000"));

        // Same trades grouped in UTC produce only 2 dates (2026-03-08 and 2026-03-09)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .param("timezone", "UTC")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points.length()").value(2))
                .andExpect(jsonPath("$.points[0].date").value("2026-03-08"))
                .andExpect(jsonPath("$.points[0].tradeCount").value(2))
                .andExpect(jsonPath("$.points[0].dailyNetPnl").value("300.0000"))
                .andExpect(jsonPath("$.points[1].date").value("2026-03-09"))
                .andExpect(jsonPath("$.points[1].tradeCount").value(2))
                .andExpect(jsonPath("$.points[1].dailyNetPnl").value("10.0000"));
    }

    @Test
    void returnsEmptyPointsForEmptyAccountAndNoTradesInPeriod() throws Exception {
        User user = createUser("empty@pnl-curve-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Empty", null, TradingAccountType.PAPER, "USD", new BigDecimal("10000.0000")
        ));
        String token = jwtService.generateAccessToken(user);

        // Empty account (ALL_TIME)
        MvcResult emptyRes = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startingBalance").value("10000.0000"))
                .andExpect(jsonPath("$.endingBalance").value("10000.0000"))
                .andExpect(jsonPath("$.points").isArray())
                .andExpect(jsonPath("$.points.length()").value(0))
                .andReturn();
        JsonNode emptyJson = objectMapper.readTree(emptyRes.getResponse().getContentAsString());
        assertTrue(emptyJson.get("period").get("from").isNull());
        assertTrue(emptyJson.get("period").get("to").isNull());

        // Prior closed trade exists, but none in selected period -> startingBalance == endingBalance == 10250.0000
        saveClosedTrade(user, account, "OLD",
                "2026-01-10T10:00:00Z", "2026-01-10T12:00:00Z",
                "250.0000", "250.0000", "0.0000", "1.00000000");

        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startingBalance").value("10250.0000"))
                .andExpect(jsonPath("$.endingBalance").value("10250.0000"))
                .andExpect(jsonPath("$.points.length()").value(0));
    }

    @Test
    void handlesArchivedAccountAndEnforces401400404ErrorCodes() throws Exception {
        User userA = createUser("sec-a@pnl-curve-test.local");
        User userB = createUser("sec-b@pnl-curve-test.local");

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
                        .param("timezone", "Invalid/Zone")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isBadRequest());
    }

    private User createUser(String email) {
        return userRepository.saveAndFlush(new User(
                "Curve",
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
