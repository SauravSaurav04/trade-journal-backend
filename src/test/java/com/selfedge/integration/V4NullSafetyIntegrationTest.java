package com.selfedge.integration;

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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class V4NullSafetyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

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

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void dashboardDenominatorsCurvesDrawdownAndCoalesceFeesRespectV4NullRules() throws Exception {
        User user = createUser("dash-v4");
        TradingAccount account = createAccount(user, "Main USD", "USD");
        String token = bearerToken(user);

        // Trade 1: CLOSED, netPnl = +100, closedAt present, fees/swap = NULL
        Trade win = new Trade(user, account, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null);
        win.closeWithManualMetrics(null, Instant.parse("2026-12-10T10:00:00Z"),
                new BigDecimal("100.00"), new BigDecimal("100.00"), null);
        tradeRepository.saveAndFlush(win);

        // Trade 2: CLOSED, netPnl = -50, closedAt present, fees/swap = NULL
        Trade loss = new Trade(user, account, null, 2L, "GBPUSD", AssetClass.FOREX, TradeSide.SELL,
                null, BigDecimal.ONE, null, null, null, null, null, null, null);
        loss.closeWithManualMetrics(null, Instant.parse("2026-12-11T10:00:00Z"),
                new BigDecimal("-50.00"), new BigDecimal("-50.00"), null);
        tradeRepository.saveAndFlush(loss);

        // Trade 3: CLOSED, ALL closing fields NULL (must count in totalClosedTrades, NOT winRate/expectancy/curve/drawdown)
        Trade nullClosed = new Trade(user, account, null, 3L, "XAUUSD", AssetClass.COMMODITY, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null);
        nullClosed.closeWithManualMetrics(null, null, null, null, null);
        tradeRepository.saveAndFlush(nullClosed);

        // Trade 4: CLOSED, netPnl = +200 but closedAt NULL (counts in summary P&L/winRate, NOT curve/drawdown)
        Trade datelessPnl = new Trade(user, account, null, 4L, "BTCUSD", AssetClass.CRYPTO, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null);
        datelessPnl.closeWithManualMetrics(null, null, new BigDecimal("200.00"), new BigDecimal("200.00"), null);
        tradeRepository.saveAndFlush(datelessPnl);

        // Summary: totalClosedTrades=4, closedWithPnlCount=3 (2 wins, 1 loss)
        // winRate = 2/3 = 66.67%, netPnl = 250.0000, expectancy = 250/3 = 83.3333
        // totalFees/totalSwapFees = 0.0000 (approved COALESCE behavior)
        // maxDrawdown = 50.0000 (from +100 down to +50 on dated trades only)
        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(4))
                .andExpect(jsonPath("$.winRate").value("66.67"))
                .andExpect(jsonPath("$.netPnl").value("250.0000"))
                .andExpect(jsonPath("$.totalFees").value("0.0000"))
                .andExpect(jsonPath("$.totalSwapFees").value("0.0000"))
                .andExpect(jsonPath("$.performance.expectancy").value("83.3333"))
                .andExpect(jsonPath("$.performance.maxDrawdownAmount").value("50.0000"));

        // Outcomes: totalClosedTrades=4, wins=2, losses=1, breakEven=0
        // winPercent = 66.67, lossPercent = 33.33, breakEvenPercent = 0.00
        mockMvc.perform(get("/api/v1/dashboard/trade-outcomes")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClosedTrades").value(4))
                .andExpect(jsonPath("$.winPercent").value("66.67"))
                .andExpect(jsonPath("$.lossPercent").value("33.33"))
                .andExpect(jsonPath("$.breakEvenPercent").value("0.00"));

        // P&L Curve ALL_TIME: must NOT throw NPE and must contain only the 2 dated+priced trades
        mockMvc.perform(get("/api/v1/dashboard/pnl-curve")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points.length()").value(2))
                .andExpect(jsonPath("$.points[0].date").value("2026-12-10"))
                .andExpect(jsonPath("$.points[1].date").value("2026-12-11"));
    }

    @Test
    void sortingRecentTradesAndCsvExportHandleNullAndExplicitZeroCleanly() throws Exception {
        User user = createUser("sort-v4");
        TradingAccount account = createAccount(user, "Sort USD", "USD");
        String token = bearerToken(user);

        Trade nullTrade = tradeRepository.saveAndFlush(new Trade(
                user, account, null, 1L, "NULLSYM", AssetClass.OTHER, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null
        ));
        Trade zeroTrade = tradeRepository.saveAndFlush(new Trade(
                user, account, null, 2L, "ZEROSYM", AssetClass.OTHER, TradeSide.BUY,
                new BigDecimal("10.00"), BigDecimal.ONE, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null,
                Instant.parse("2026-12-10T10:00:00Z"), null
        ));

        // Recent trades is ordered strictly by tradeNumber DESC (zeroTrade #2 before nullTrade #1)
        mockMvc.perform(get("/api/v1/dashboard/recent-trades")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades[0].id").value(zeroTrade.getId().toString()))
                .andExpect(jsonPath("$.trades[1].id").value(nullTrade.getId().toString()))
                .andExpect(jsonPath("$.trades[1].entryPrice").value(nullValue()))
                .andExpect(jsonPath("$.trades[1].fees").value(nullValue()))
                .andExpect(jsonPath("$.trades[1].openedAt").value(nullValue()));

        // Sorting by ENTRY_PRICE / FEES / SWAP_FEE / TRADE_DATE puts NULL last in both ASC and DESC
        for (String sortBy : new String[]{"ENTRY_PRICE", "FEES", "SWAP_FEE", "TRADE_DATE"}) {
            for (String sortDir : new String[]{"ASC", "DESC"}) {
                mockMvc.perform(get("/api/v1/trades")
                                .header(HttpHeaders.AUTHORIZATION, token)
                                .param("accountId", account.getId().toString())
                                .param("sortBy", sortBy)
                                .param("sortDir", sortDir))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.trades[0].id").value(zeroTrade.getId().toString()))
                        .andExpect(jsonPath("$.trades[1].id").value(nullTrade.getId().toString()));
            }
        }

        // CSV export emits explicit 0.0000 for zeroTrade and empty cells for nullTrade
        mockMvc.perform(get("/api/v1/trades/export")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "TRADE_NUMBER")
                        .param("sortDir", "ASC"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String csv = result.getResponse().getContentAsString();
                    org.junit.jupiter.api.Assertions.assertTrue(csv.contains("1,NULLSYM,OTHER,BUY,OPEN,,USD,1.00000000,,,,,,,,,,,,"));
                    org.junit.jupiter.api.Assertions.assertTrue(csv.contains("2,ZEROSYM,OTHER,BUY,OPEN,,USD,1.00000000,0.0000,0.0000,10.00000000"));
                });
    }

    private User createUser(String suffix) {
        String email = "v4-null-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "V4", "Tester", email, "hashed-password", UserRole.USER, Instant.now(), "1.0"
        ));
    }

    private TradingAccount createAccount(User user, String name, String currency) {
        return tradingAccountRepository.save(new TradingAccount(
                user, name, "Broker", TradingAccountType.LIVE, currency, new BigDecimal("10000.0000")
        ));
    }

    private String bearerToken(User user) {
        return "Bearer " + jwtService.generateAccessToken(user);
    }
}
