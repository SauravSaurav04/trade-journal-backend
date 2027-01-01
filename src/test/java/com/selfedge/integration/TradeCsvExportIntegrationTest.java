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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TradeCsvExportIntegrationTest {

    private static final String EXPORT_ENDPOINT = "/api/v1/trades/export";

    private static final String EXPECTED_HEADER =
            "Trade #,Instrument,Asset Class,Side,Status,Strategy,Currency,Quantity,Fees,Swap Fee,"
                    + "Entry Price,Exit Price,Stop Loss,Take Profit,Planned Risk,Gross P&L,Net P&L,"
                    + "R Multiple,Opened At (UTC),Closed At (UTC),Notes";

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
    void unauthenticatedAndCrossUserRequestsAreRejected() throws Exception {
        User other = createUser("other");
        TradingAccount otherAccount = createAccount(other, "Other", "USD", false);
        User user = createUser("requester");

        mockMvc.perform(get(EXPORT_ENDPOINT).param("accountId", otherAccount.getId().toString()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get(EXPORT_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(user))
                        .param("accountId", otherAccount.getId().toString()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(EXPORT_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(user)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void exportsAllMatchingTradesAcrossPagesIncludingArchivedAccounts() throws Exception {
        User user = createUser("all-rows");
        TradingAccount archived = createAccount(user, "Real Funded / #1", "EUR", true);

        for (long i = 1; i <= 12; i++) {
            createClosedTrade(
                    user, archived, null, i, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                    "1.0600", "1.0650", "100", "0.50", "0.00", "10.00",
                    Instant.parse("2026-12-01T08:00:00Z").plusSeconds(i * 3600),
                    Instant.parse("2026-12-01T09:00:00Z").plusSeconds(i * 3600),
                    null
            );
        }

        MvcResult result = mockMvc.perform(get(EXPORT_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(user))
                        .param("accountId", archived.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment;")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("trades-real-funded-1-")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andReturn();

        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertEquals(13, lines.length, "Expected 1 header row + 12 trade rows (not paginated)");
        assertEquals(EXPECTED_HEADER, lines[0]);
        assertTrue(lines[1].startsWith("12,EURUSD,"));
        assertTrue(lines[12].startsWith("1,EURUSD,"));
    }

    @Test
    void respectsFiltersSearchSortAndProtectsAgainstCsvFormulaInjection() throws Exception {
        User user = createUser("csv-sec");
        TradingAccount account = createAccount(user, "Main", "USD", false);
        Strategy formulaStrategy = strategyRepository.save(new Strategy(user, "=HYPERLINK(\"http://evil\")", null));

        // Losing trade with negative numeric values AND dangerous text characters / RFC 4180 quotes/commas/newlines
        // gross = (1.0500 - 1.0600) * 1000 = -10.0000
        // net = -10.0000 - 1.0000 - (-0.2500) = -10.7500
        // rMultiple = -10.7500 / 10.0000 = -1.0750
        createClosedTrade(
                user, account, formulaStrategy, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "1.0500", "1000", "1.00", "-0.25", "10.00",
                Instant.parse("2026-12-10T08:00:00Z"),
                Instant.parse("2026-12-10T09:00:00Z"),
                "  =CMD|' /C calc'!A0, \"quoted\"\nline2"
        );

        // Second trade filtered out by search="eur"
        createClosedTrade(
                user, account, null, 2L, "XAUUSD", AssetClass.COMMODITY, TradeSide.SELL,
                "2000.00", "1990.00", "1.00", "0.50", "0.00", "10.00",
                Instant.parse("2026-12-15T08:00:00Z"),
                Instant.parse("2026-12-15T09:00:00Z"),
                "Gold trade"
        );

        MvcResult result = mockMvc.perform(get(EXPORT_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(user))
                        .param("accountId", account.getId().toString())
                        .param("search", "eur")
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-31")
                        .param("sortBy", "TRADE_NUMBER")
                        .param("sortDir", "ASC"))
                .andExpect(status().isOk())
                .andReturn();

        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertTrue(csv.startsWith(EXPECTED_HEADER + "\r\n"));
        // Strategy formula neutralized with leading apostrophe and RFC 4180 quotes escaped
        assertTrue(csv.contains("\"'=HYPERLINK(\"\"http://evil\"\")\""));
        // Notes with leading whitespace + '=' neutralized AND commas/quotes/newline escaped
        assertTrue(csv.contains("\"'  =CMD|' /C calc'!A0, \"\"quoted\"\"\nline2\""));
        // Numeric negative values remain clean numbers (NOT prefixed with apostrophe)
        assertTrue(csv.contains(",-0.2500,"));
        assertTrue(csv.contains(",-10.0000,-10.7500,-1.0750,"));
        assertFalse(csv.contains(",'-10.7500,"));
        // Filtered-out trade is absent
        assertFalse(csv.contains("XAUUSD"));
    }

    @Test
    void emptyFilteredExportReturnsHeaderOnly() throws Exception {
        User user = createUser("empty-csv");
        TradingAccount account = createAccount(user, "Empty", "USD", false);

        MvcResult result = mockMvc.perform(get(EXPORT_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(user))
                        .param("accountId", account.getId().toString()))
                .andExpect(status().isOk())
                .andReturn();

        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertEquals(EXPECTED_HEADER + "\r\n", csv);
    }

    private User createUser(String suffix) {
        String email = "csv-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "Csv",
                "Tester",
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
                TradingAccountType.FUNDED,
                currency,
                new BigDecimal("10000.0000")
        );
        if (archived) {
            account.archive();
        }
        return tradingAccountRepository.save(account);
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
