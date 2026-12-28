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
class DashboardTradeOutcomesIntegrationTest {

    private static final String ENDPOINT = "/api/v1/dashboard/trade-outcomes";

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
                "DELETE FROM trades WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@trade-outcomes-test.local')"
        );
        jdbcTemplate.update(
                "DELETE FROM trading_accounts WHERE user_id IN (SELECT id FROM users WHERE email LIKE '%@trade-outcomes-test.local')"
        );
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@trade-outcomes-test.local'");
    }

    @Test
    void calculatesTradeOutcomesMatchingExactContractSchemaAndBoundaries() throws Exception {
        User user = createUser("outcomes@trade-outcomes-test.local");
        User otherUser = createUser("other@trade-outcomes-test.local");

        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Main Live", "IBKR", TradingAccountType.LIVE, "USD", new BigDecimal("25000.0000")
        ));
        TradingAccount otherAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                otherUser, "Other Account", "Broker", TradingAccountType.LIVE, "EUR", new BigDecimal("10000.0000")
        ));

        // Another user's trade in range -> must NEVER leak
        saveClosedTrade(otherUser, otherAccount, "LEAK",
                "2026-12-05T10:00:00Z", "2026-12-05T11:00:00Z",
                "99999.0000", "99999.0000", "0.0000", "1.00000000");

        // Trade before [from, to) -> EXCLUDED
        saveClosedTrade(user, account, "BEFORE",
                "2026-11-30T22:00:00Z", "2026-11-30T23:59:59Z",
                "500.0000", "500.0000", "0.0000", "1.00000000");

        // In-range CLOSED trades for CUSTOM 2026-12-01..2026-12-31 UTC (7W, 4L, 1BE = 12)
        // Wins sum = 2225.0000 (one trade uses non-1 FX rate to verify net_pnl is used directly)
        saveClosedTrade(user, account, "W1", "2026-12-01T00:00:00Z", "2026-12-01T00:00:00Z", "235.0000", "225.0000", "10.0000", "1.10000000");
        saveClosedTrade(user, account, "W2", "2026-12-02T10:00:00Z", "2026-12-02T11:00:00Z", "305.0000", "300.0000", "5.0000", "1.00000000");
        saveClosedTrade(user, account, "W3", "2026-12-03T10:00:00Z", "2026-12-03T11:00:00Z", "405.0000", "400.0000", "5.0000", "1.00000000");
        saveClosedTrade(user, account, "W4", "2026-12-04T10:00:00Z", "2026-12-04T11:00:00Z", "300.0000", "300.0000", "0.0000", "1.00000000");
        saveClosedTrade(user, account, "W5", "2026-12-05T10:00:00Z", "2026-12-05T11:00:00Z", "300.0000", "300.0000", "0.0000", "1.00000000");
        saveClosedTrade(user, account, "W6", "2026-12-06T10:00:00Z", "2026-12-06T11:00:00Z", "400.0000", "400.0000", "0.0000", "1.00000000");
        saveClosedTrade(user, account, "W7", "2026-12-07T10:00:00Z", "2026-12-07T11:00:00Z", "300.0000", "300.0000", "0.0000", "1.00000000");
        // Losses sum magnitude = 979.5000
        saveClosedTrade(user, account, "L1", "2026-12-08T10:00:00Z", "2026-12-08T11:00:00Z", "-195.0000", "-200.0000", "5.0000", "1.00000000");
        saveClosedTrade(user, account, "L2", "2026-12-09T10:00:00Z", "2026-12-09T11:00:00Z", "-275.0000", "-279.5000", "4.5000", "1.00000000");
        saveClosedTrade(user, account, "L3", "2026-12-10T10:00:00Z", "2026-12-10T11:00:00Z", "-200.0000", "-200.0000", "0.0000", "1.00000000");
        saveClosedTrade(user, account, "L4", "2026-12-11T10:00:00Z", "2026-12-11T11:00:00Z", "-300.0000", "-300.0000", "0.0000", "1.00000000");
        // Break-even (positive gross_pnl wiped out by fees -> net_pnl == 0)
        saveClosedTrade(user, account, "BE1", "2026-12-12T10:00:00Z", "2026-12-12T11:00:00Z", "2.5000", "0.0000", "2.5000", "1.00000000");

        // Trade at exclusive upper bound (2027-01-01T00:00:00Z) -> EXCLUDED
        saveClosedTrade(user, account, "AFTER",
                "2026-12-31T23:00:00Z", "2027-01-01T00:00:00Z",
                "900.0000", "900.0000", "0.0000", "1.00000000");

        // Open trade in range -> EXCLUDED
        saveOpenTrade(user, account, "OPEN1", "2026-12-15T10:00:00Z");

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
                .andExpect(jsonPath("$.totalClosedTrades").value(12))
                .andExpect(jsonPath("$.wins").value(7))
                .andExpect(jsonPath("$.losses").value(4))
                .andExpect(jsonPath("$.breakEven").value(1))
                .andExpect(jsonPath("$.winPercent").value("58.33"))
                .andExpect(jsonPath("$.lossPercent").value("33.33"))
                .andExpect(jsonPath("$.breakEvenPercent").value("8.33"))
                .andExpect(jsonPath("$.averageWin").value("317.8571"))
                .andExpect(jsonPath("$.averageLoss").value("244.8750"))
                .andExpect(jsonPath("$.grossProfit").value("2225.0000"))
                .andExpect(jsonPath("$.grossLoss").value("979.5000"))
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertFalse(root.get("period").has("allTime"));
        assertTrue(root.get("winPercent").isString());
        assertTrue(root.get("lossPercent").isString());
        assertTrue(root.get("breakEvenPercent").isString());
        assertTrue(root.get("averageWin").isString());
        assertTrue(root.get("averageLoss").isString());
        assertTrue(root.get("grossProfit").isString());
        assertTrue(root.get("grossLoss").isString());
    }

    @Test
    void handlesEmptyAccountNoWinsNoLossesAndNoTradesInRange() throws Exception {
        User user = createUser("edge@trade-outcomes-test.local");
        String token = jwtService.generateAccessToken(user);

        // Empty account (ALL_TIME)
        TradingAccount emptyAcc = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Empty", null, TradingAccountType.PAPER, "USD", new BigDecimal("10000.0000")
        ));
        saveOpenTrade(user, emptyAcc, "OPEN_ONLY", "2026-12-01T10:00:00Z");

        MvcResult emptyRes = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", emptyAcc.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(0))
                .andExpect(jsonPath("$.wins").value(0))
                .andExpect(jsonPath("$.losses").value(0))
                .andExpect(jsonPath("$.breakEven").value(0))
                .andExpect(jsonPath("$.grossProfit").value("0.0000"))
                .andExpect(jsonPath("$.grossLoss").value("0.0000"))
                .andReturn();
        JsonNode emptyJson = objectMapper.readTree(emptyRes.getResponse().getContentAsString());
        assertTrue(emptyJson.get("period").get("from").isNull());
        assertTrue(emptyJson.get("period").get("to").isNull());
        assertTrue(emptyJson.get("winPercent").isNull());
        assertTrue(emptyJson.get("lossPercent").isNull());
        assertTrue(emptyJson.get("breakEvenPercent").isNull());
        assertTrue(emptyJson.get("averageWin").isNull());
        assertTrue(emptyJson.get("averageLoss").isNull());

        // Wins only (no losses -> averageLoss null, grossLoss 0.0000)
        TradingAccount winOnly = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Win Only", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        saveClosedTrade(user, winOnly, "W1", "2026-12-01T10:00:00Z", "2026-12-01T12:00:00Z",
                "300.0000", "295.0000", "5.0000", "1.00000000");

        MvcResult winOnlyRes = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", winOnly.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.wins").value(1))
                .andExpect(jsonPath("$.losses").value(0))
                .andExpect(jsonPath("$.winPercent").value("100.00"))
                .andExpect(jsonPath("$.lossPercent").value("0.00"))
                .andExpect(jsonPath("$.breakEvenPercent").value("0.00"))
                .andExpect(jsonPath("$.averageWin").value("295.0000"))
                .andExpect(jsonPath("$.grossProfit").value("295.0000"))
                .andExpect(jsonPath("$.grossLoss").value("0.0000"))
                .andReturn();
        assertTrue(objectMapper.readTree(winOnlyRes.getResponse().getContentAsString()).get("averageLoss").isNull());

        // Losses only (no wins -> averageWin null, grossProfit 0.0000)
        TradingAccount lossOnly = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Loss Only", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000.0000")
        ));
        saveClosedTrade(user, lossOnly, "L1", "2026-12-01T10:00:00Z", "2026-12-01T12:00:00Z",
                "-150.0000", "-155.0000", "5.0000", "1.00000000");

        MvcResult lossOnlyRes = mockMvc.perform(get(ENDPOINT)
                        .param("accountId", lossOnly.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.wins").value(0))
                .andExpect(jsonPath("$.losses").value(1))
                .andExpect(jsonPath("$.winPercent").value("0.00"))
                .andExpect(jsonPath("$.lossPercent").value("100.00"))
                .andExpect(jsonPath("$.averageLoss").value("155.0000"))
                .andExpect(jsonPath("$.grossProfit").value("0.0000"))
                .andExpect(jsonPath("$.grossLoss").value("155.0000"))
                .andReturn();
        assertTrue(objectMapper.readTree(lossOnlyRes.getResponse().getContentAsString()).get("averageWin").isNull());

        // No closed trades in selected date range (even though trade exists outside)
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", winOnly.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-11-01")
                        .param("toDate", "2026-11-30")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(0))
                .andExpect(jsonPath("$.grossProfit").value("0.0000"))
                .andExpect(jsonPath("$.grossLoss").value("0.0000"));
    }

    @Test
    void respectsTimezoneAndDstBoundariesAndEnforces401400404ErrorCodes() throws Exception {
        User userA = createUser("sec-a@trade-outcomes-test.local");
        User userB = createUser("sec-b@trade-outcomes-test.local");

        TradingAccount archivedA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "Archived TZ", null, TradingAccountType.FUNDED, "USD", new BigDecimal("5000.0000")
        ));
        archivedA.archive();
        tradingAccountRepository.saveAndFlush(archivedA);

        // 2026-03-08T04:30:00Z = 2026-03-07 23:30 EST -> excluded from 2026-03-08 America/New_York
        saveClosedTrade(userA, archivedA, "PREV", "2026-03-08T04:00:00Z", "2026-03-08T04:30:00Z",
                "100.0000", "100.0000", "0.0000", "1.00000000");
        // 2026-03-09T03:30:00Z = 2026-03-08 23:30 EDT (23h DST spring-forward day) -> included!
        saveClosedTrade(userA, archivedA, "DST", "2026-03-09T03:00:00Z", "2026-03-09T03:30:00Z",
                "-75.0000", "-75.0000", "0.0000", "1.00000000");

        String tokenA = jwtService.generateAccessToken(userA);
        String tokenB = jwtService.generateAccessToken(userB);

        // Archived account owned by user A remains readable with DST-safe local boundaries
        mockMvc.perform(get(ENDPOINT)
                        .param("accountId", archivedA.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("timezone", "America/New_York")
                        .param("fromDate", "2026-03-08")
                        .param("toDate", "2026-03-08")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.from").value("2026-03-08T05:00:00Z"))
                .andExpect(jsonPath("$.period.to").value("2026-03-09T04:00:00Z"))
                .andExpect(jsonPath("$.totalClosedTrades").value(1))
                .andExpect(jsonPath("$.wins").value(0))
                .andExpect(jsonPath("$.losses").value(1))
                .andExpect(jsonPath("$.grossLoss").value("75.0000"));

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

        // Missing / malformed parameters -> 400
        mockMvc.perform(get(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA))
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
                "Outcome",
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
