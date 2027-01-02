package com.selfedge.integration;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.yaml.snakeyaml.Yaml;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TradeUpdateIntegrationTest {

    private static final String BASE_ENDPOINT = "/api/v1/trades";

    @Autowired
    private MockMvc mockMvc;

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

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM strategies");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void unauthenticatedPatchReturns401() throws Exception {
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"test\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void enforcesOwnershipWith404AndBlocksArchivedAccountEditsWith409() throws Exception {
        User owner = createUser("owner");
        User other = createUser("other");
        TradingAccount archivedAccount = createAccount(owner, "Archived", "USD", true);
        TradingAccount otherArchived = createAccount(other, "Other Archived", "USD", true);

        Trade ownerArchivedTrade = createOpenTrade(
                owner, archivedAccount, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "100", "1.0500", "1.0800", "0.50", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), "Locked"
        );
        Trade otherTrade = createOpenTrade(
                other, otherArchived, null, 1L, "GBPUSD", AssetClass.FOREX, TradeSide.SELL,
                "1.2700", "100", null, null, "0.50", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), "Other"
        );

        String ownerToken = bearerToken(owner);

        // Cross-user IDOR on archived account MUST return 404 (not 409)
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + otherTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"tamper\"}"))
                .andExpect(status().isNotFound());

        // Non-existent trade returns 404
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"missing\"}"))
                .andExpect(status().isNotFound());

        // Owner editing trade in archived account returns 409 Conflict
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + ownerArchivedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"try edit\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void editOpenTradePreservesOpenLifecycleAndSupportsClearingNullableFields() throws Exception {
        User user = createUser("edit-open");
        TradingAccount account = createAccount(user, "Active", "USD", false);
        Strategy strategy = strategyRepository.save(new Strategy(user, "Breakout", "desc"));

        Trade trade = createOpenTrade(
                user, account, strategy, 5L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.06000000", "1000.00000000", "1.05500000", "1.07500000", "1.0000", "0.2500", "5.0000",
                Instant.parse("2026-12-10T10:00:00Z"), "Initial note"
        );

        String token = bearerToken(user);

        // Update subset of fields, explicitly clear stopLoss, notes & strategyId, attempt to tamper tradeNumber
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "entryPrice": "1.06200000",
                                  "swapFee": "-0.5000",
                                  "stopLoss": null,
                                  "notes": null,
                                  "tradeNumber": 999,
                                  "strategyId": null
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.tradeNumber").value(5))
                .andExpect(jsonPath("$.accountId").value(account.getId().toString()))
                .andExpect(jsonPath("$.strategyId").doesNotExist())
                .andExpect(jsonPath("$.strategyName").doesNotExist())
                .andExpect(jsonPath("$.instrument").value("EURUSD"))
                .andExpect(jsonPath("$.entryPrice").value("1.06200000"))
                .andExpect(jsonPath("$.takeProfit").value("1.07500000"))
                .andExpect(jsonPath("$.swapFee").value("-0.5000"))
                .andExpect(jsonPath("$.stopLoss").doesNotExist())
                .andExpect(jsonPath("$.notes").doesNotExist())
                .andExpect(jsonPath("$.exitPrice").doesNotExist())
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.grossPnl").doesNotExist())
                .andExpect(jsonPath("$.netPnl").doesNotExist())
                .andExpect(jsonPath("$.rMultiple").doesNotExist());
    }

    @Test
    void closeOpenTradeDoesNotAutoCalculateMetricsAndBlocksReopening() throws Exception {
        User user = createUser("close-trade");
        TradingAccount account = createAccount(user, "Active", "USD", false);

        Trade trade = createOpenTrade(
                user, account, null, 1L, "XAUUSD", AssetClass.COMMODITY, TradeSide.BUY,
                "2000.00", "2.00", "1990.00", "2020.00", "1.50", "-0.50", "20.00",
                Instant.parse("2026-12-10T10:00:00Z"), "Gold long"
        );

        String token = bearerToken(user);

        // V4: Closing an OPEN trade MUST NOT auto-calculate omitted grossPnl, netPnl, or rMultiple.
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "CLOSED",
                                  "exitPrice": "2015.00",
                                  "closedAt": "2026-12-11T12:00:00Z"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.exitPrice").value("2015.00000000"))
                .andExpect(jsonPath("$.closedAt").value("2026-12-11T12:00:00Z"))
                .andExpect(jsonPath("$.tradeDate").value("2026-12-11T12:00:00Z"))
                .andExpect(jsonPath("$.grossPnl").doesNotExist())
                .andExpect(jsonPath("$.netPnl").doesNotExist())
                .andExpect(jsonPath("$.rMultiple").doesNotExist());

        // Reopening CLOSED -> OPEN must be rejected with 409 Conflict
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "OPEN",
                                  "exitPrice": null,
                                  "closedAt": null
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void editClosedTradePreservesOmittedRealizedMetricsAndPersistsManualValuesVerbatim() throws Exception {
        User user = createUser("manual-pnl");
        TradingAccount account = createAccount(user, "Active", "USD", false);

        Trade closed = createClosedTrade(
                user, account, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "1.0700", "1000", "1.00", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"),
                Instant.parse("2026-12-10T12:00:00Z"),
                "Initial closed"
        );
        // Initial: gross = +10.0000, net = +9.0000, r = +0.9000

        String token = bearerToken(user);

        // D-02: Updating swapFee to 0.7500 while grossPnl (10.00) & fees (1.00) are present auto-recalculates netPnl = 8.2500
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closed.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "side": "SELL",
                                  "exitPrice": "1.0550",
                                  "swapFee": "0.7500",
                                  "plannedRisk": "0.0000",
                                  "notes": "Updated note only"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.side").value("SELL"))
                .andExpect(jsonPath("$.notes").value("Updated note only"))
                .andExpect(jsonPath("$.grossPnl").value("10.0000"))
                .andExpect(jsonPath("$.netPnl").value("8.2500"))
                .andExpect(jsonPath("$.rMultiple").value("0.9000"))
                .andExpect(jsonPath("$.plannedRisk").value("0.0000"));

        // D-02 Case B mismatch rejected (42.1250 - 1.0000 - 0.7500 = 40.3750 != 38.5000)
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closed.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "grossPnl": "42.1250",
                                  "netPnl": "38.5000",
                                  "rMultiple": "2.7500"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // D-02 Case B match accepted (42.1250 - 1.0000 - 0.7500 = 40.3750)
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closed.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "grossPnl": "42.1250",
                                  "netPnl": "40.3750",
                                  "rMultiple": "2.7500"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grossPnl").value("42.1250"))
                .andExpect(jsonPath("$.netPnl").value("40.3750"))
                .andExpect(jsonPath("$.rMultiple").value("2.7500"));

        // Editing notes again still preserves the financial values verbatim
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closed.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"Second edit\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grossPnl").value("42.1250"))
                .andExpect(jsonPath("$.netPnl").value("40.3750"))
                .andExpect(jsonPath("$.rMultiple").value("2.7500"));

        // Dashboard summary immediately reflects netPnl (40.3750)
        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netPnl").value("40.3750"))
                .andExpect(jsonPath("$.grossPnl").value("42.1250"))
                .andExpect(jsonPath("$.totalSwapFees").value("0.7500"));

        // Explicit null clears rMultiple on CLOSED trade
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closed.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rMultiple\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rMultiple").doesNotExist())
                .andExpect(jsonPath("$.grossPnl").value("42.1250"))
                .andExpect(jsonPath("$.netPnl").value("40.3750"));
    }

    @Test
    void accountTransferSupportsSameCurrencyAndBlocksCrossCurrencyArchivedOtherUserAndDuplicateNumber() throws Exception {
        User owner = createUser("xfer-owner");
        User other = createUser("xfer-other");
        TradingAccount usdSource = createAccount(owner, "USD Source", "USD", false);
        TradingAccount usdTarget = createAccount(owner, "USD Target", "USD", false);
        TradingAccount usdArchived = createAccount(owner, "USD Archived", "USD", true);
        TradingAccount eurTarget = createAccount(owner, "EUR Target", "EUR", false);
        TradingAccount otherUsd = createAccount(other, "Other USD", "USD", false);

        Trade trade = createClosedTrade(
                owner, usdSource, null, 7L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "1.0700", "1000", "1.00", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"),
                Instant.parse("2026-12-10T12:00:00Z"),
                "Move me"
        );
        String token = bearerToken(owner);

        // Null accountId -> 400
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":null}"))
                .andExpect(status().isBadRequest());

        // Another user's account -> 404
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\"}".formatted(otherUsd.getId())))
                .andExpect(status().isNotFound());

        // Archived target account -> 409
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\"}".formatted(usdArchived.getId())))
                .andExpect(status().isConflict());

        // Cross-currency transfer USD -> EUR -> 409
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\"}".formatted(eurTarget.getId())))
                .andExpect(status().isConflict());

        // Duplicate trade number on destination -> 409 (tradeNumber unchanged)
        Trade blocking = createOpenTrade(
                owner, usdTarget, null, 7L, "GBPUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.2500", "100", null, null, "0.00", "0.00", "5.00",
                Instant.parse("2026-12-09T10:00:00Z"), "Existing #7"
        );
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\"}".formatted(usdTarget.getId())))
                .andExpect(status().isConflict());

        // Remove duplicate trade and verify successful same-currency transfer preserves tradeNumber = 7
        tradeRepository.delete(blocking);
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\"}".formatted(usdTarget.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(usdTarget.getId().toString()))
                .andExpect(jsonPath("$.accountName").value("USD Target"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.tradeNumber").value(7));
    }

    @Test
    void strategyAssignmentClearingAndOwnershipValidation() throws Exception {
        User owner = createUser("strat-owner");
        User other = createUser("strat-other");
        TradingAccount account = createAccount(owner, "Active", "USD", false);
        Strategy ownedStrategy = strategyRepository.save(new Strategy(owner, "Breakout", "Owned"));
        Strategy otherStrategy = strategyRepository.save(new Strategy(other, "Secret", "Other"));

        Trade trade = createOpenTrade(
                owner, account, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "100", null, null, "0.50", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), null
        );
        String token = bearerToken(owner);

        // Assign another user's strategy -> 404
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategyId\":\"%s\"}".formatted(otherStrategy.getId())))
                .andExpect(status().isNotFound());

        // Assign owned strategy -> 200
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategyId\":\"%s\"}".formatted(ownedStrategy.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategyId").value(ownedStrategy.getId().toString()))
                .andExpect(jsonPath("$.strategyName").value("Breakout"));

        // Clear strategy with explicit null -> 200
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"strategyId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategyId").doesNotExist())
                .andExpect(jsonPath("$.strategyName").doesNotExist());
    }

    @Test
    void closeOpenTradeWithExplicitManualMetricsPersistsVerbatim() throws Exception {
        User user = createUser("close-manual");
        TradingAccount account = createAccount(user, "Active", "USD", false);

        Trade trade = createOpenTrade(
                user, account, null, 1L, "XAUUSD", AssetClass.COMMODITY, TradeSide.BUY,
                "2000.00", "2.00", "1990.00", "2020.00", "1.50", "-0.50", "20.00",
                Instant.parse("2026-12-10T10:00:00Z"), "Gold long"
        );
        String token = bearerToken(user);

        // D-02 Case B mismatch rejected (50.00 - 1.50 - (-0.50) = 49.00 != 48.25)
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "CLOSED",
                                  "exitPrice": "2015.00",
                                  "closedAt": "2026-12-11T12:00:00Z",
                                  "grossPnl": "50.0000",
                                  "netPnl": "48.2500",
                                  "rMultiple": "2.4125"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // D-02 Case B exact match accepted
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + trade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "CLOSED",
                                  "exitPrice": "2015.00",
                                  "closedAt": "2026-12-11T12:00:00Z",
                                  "grossPnl": "50.0000",
                                  "netPnl": "49.0000",
                                  "rMultiple": "2.4125"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.grossPnl").value("50.0000"))
                .andExpect(jsonPath("$.netPnl").value("49.0000"))
                .andExpect(jsonPath("$.rMultiple").value("2.4125"));
    }

    @Test
    void manualPnlAndRMultipleValidationRejectsOpenValuesNullsAndExcessScale() throws Exception {
        User user = createUser("pnl-validation");
        TradingAccount account = createAccount(user, "Active", "USD", false);

        Trade openTrade = createOpenTrade(
                user, account, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "100", null, null, "0.50", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), null
        );
        Trade closedTrade = createClosedTrade(
                user, account, null, 2L, "GBPUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.2500", "1.2600", "1000", "1.00", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"),
                Instant.parse("2026-12-10T12:00:00Z"),
                null
        );
        String token = bearerToken(user);

        // OPEN trade rejects non-null realized metrics
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grossPnl\":\"10.0000\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"netPnl\":\"9.0000\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rMultiple\":\"1.5000\"}"))
                .andExpect(status().isBadRequest());

        // V4: CLOSED trade allows clearing grossPnl / netPnl / entryPrice / openedAt / fees / swapFee via explicit null
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "entryPrice": null,
                                  "openedAt": null,
                                  "fees": null,
                                  "swapFee": null,
                                  "grossPnl": null,
                                  "netPnl": null
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryPrice").doesNotExist())
                .andExpect(jsonPath("$.openedAt").doesNotExist())
                .andExpect(jsonPath("$.fees").doesNotExist())
                .andExpect(jsonPath("$.swapFee").doesNotExist())
                .andExpect(jsonPath("$.grossPnl").doesNotExist())
                .andExpect(jsonPath("$.netPnl").doesNotExist());

        // Scale > 4 rejected
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grossPnl\":\"1.12345\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"netPnl\":\"1.12345\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rMultiple\":\"1.12345\"}"))
                .andExpect(status().isBadRequest());

        // Overflow NUMERIC(19,4) / NUMERIC(10,4) rejected
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grossPnl\":\"1000000000000000.0000\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + closedTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rMultiple\":\"1000000.0000\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidUpdatesReturn400() throws Exception {
        User user = createUser("validation");
        TradingAccount account = createAccount(user, "Active", "USD", false);

        Trade openTrade = createOpenTrade(
                user, account, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "100", null, null, "0.50", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), null
        );
        String token = bearerToken(user);

        // Negative fees
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fees\":\"-1.00\"}"))
                .andExpect(status().isBadRequest());

        // Negative plannedRisk
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plannedRisk\":\"-5.00\"}"))
                .andExpect(status().isBadRequest());

        // Non-positive entryPrice
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryPrice\":\"0\"}"))
                .andExpect(status().isBadRequest());

        // Explicitly nulling required field
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instrument\":null}"))
                .andExpect(status().isBadRequest());

        // Blank instrument
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instrument\":\"   \"}"))
                .andExpect(status().isBadRequest());

        // Setting exitPrice while remaining OPEN
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exitPrice\":\"1.0700\"}"))
                .andExpect(status().isBadRequest());

        // closedAt earlier than openedAt
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "CLOSED",
                                  "exitPrice": "1.0700",
                                  "closedAt": "2026-12-09T10:00:00Z"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Precision overflow for NUMERIC(19,8)
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryPrice\":\"999999999999.00000000\"}"))
                .andExpect(status().isBadRequest());

        // V4 rule: OPEN -> CLOSED with all five closing fields omitted is valid and leaves them NULL
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + openTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CLOSED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.exitPrice").value(nullValue()))
                .andExpect(jsonPath("$.closedAt").value(nullValue()))
                .andExpect(jsonPath("$.grossPnl").value(nullValue()))
                .andExpect(jsonPath("$.netPnl").value(nullValue()))
                .andExpect(jsonPath("$.rMultiple").value(nullValue()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void openApiSpecDefinesPatchTradeAndConflictError() throws Exception {
        MvcResult result = mockMvc.perform(get("/docs/trade-journal-backend.yaml"))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, Object> spec = new Yaml().load(result.getResponse().getContentAsString());
        assertNotNull(spec);
        Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
        Map<String, Object> tradeById = (Map<String, Object>) paths.get("/api/v1/trades/{tradeId}");
        assertTrue(tradeById.containsKey("patch"));

        Map<String, Object> components = (Map<String, Object>) spec.get("components");
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        assertTrue(schemas.containsKey("TradeUpdateRequest"));
        Map<String, Object> responses = (Map<String, Object>) components.get("responses");
        assertTrue(responses.containsKey("ConflictError"));
    }

    private User createUser(String suffix) {
        String email = "trade-upd-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "Trade",
                "Editor",
                email,
                "hashed-password",
                UserRole.USER,
                Instant.now(),
                "1.0"
        ));
    }

    private TradingAccount createAccount(User user, String name, String currency, boolean archived) {
        TradingAccount account = new TradingAccount(
                user,
                name,
                "Broker",
                TradingAccountType.LIVE,
                currency,
                new BigDecimal("10000.0000")
        );
        if (archived) {
            account.archive();
        }
        return tradingAccountRepository.save(account);
    }

    private Trade createOpenTrade(
            User user,
            TradingAccount account,
            Strategy strategy,
            long tradeNumber,
            String instrument,
            AssetClass assetClass,
            TradeSide side,
            String entryPrice,
            String quantity,
            String stopLoss,
            String takeProfit,
            String fees,
            String swapFee,
            String plannedRisk,
            Instant openedAt,
            String notes
    ) {
        return tradeRepository.save(new Trade(
                user, account, strategy, tradeNumber, instrument, assetClass, side,
                new BigDecimal(entryPrice),
                new BigDecimal(quantity),
                stopLoss != null ? new BigDecimal(stopLoss) : null,
                takeProfit != null ? new BigDecimal(takeProfit) : null,
                new BigDecimal(fees),
                new BigDecimal(swapFee),
                plannedRisk != null ? new BigDecimal(plannedRisk) : null,
                openedAt,
                notes
        ));
    }

    private Trade createClosedTrade(
            User user,
            TradingAccount account,
            Strategy strategy,
            long tradeNumber,
            String instrument,
            AssetClass assetClass,
            TradeSide side,
            String entryPrice,
            String exitPrice,
            String quantity,
            String fees,
            String swapFee,
            String plannedRisk,
            Instant openedAt,
            Instant closedAt,
            String notes
    ) {
        Trade trade = new Trade(
                user, account, strategy, tradeNumber, instrument, assetClass, side,
                new BigDecimal(entryPrice),
                new BigDecimal(quantity),
                null, null,
                new BigDecimal(fees),
                new BigDecimal(swapFee),
                plannedRisk != null ? new BigDecimal(plannedRisk) : null,
                openedAt,
                notes
        );
        trade.close(new BigDecimal(exitPrice), closedAt);
        return tradeRepository.save(trade);
    }

    private String bearerToken(User user) {
        return "Bearer " + jwtService.generateAccessToken(user);
    }
}
