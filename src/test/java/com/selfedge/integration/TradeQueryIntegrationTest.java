package com.selfedge.integration;

import com.selfedge.dto.trade.TradeSortField;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class TradeQueryIntegrationTest {

    private static final String LIST_ENDPOINT = "/api/v1/trades";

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

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM strategies");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(get(LIST_ENDPOINT).param("accountId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(get(LIST_ENDPOINT + "/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void invalidParametersReturn400() throws Exception {
        User user = createUser("invalid-params");
        TradingAccount account = createAccount(user, "Main", "USD", false);
        String token = bearerToken(user);

        // Missing accountId
        mockMvc.perform(get(LIST_ENDPOINT).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // Invalid accountId UUID
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", "not-a-uuid"))
                .andExpect(status().isBadRequest());

        // Invalid tradeId UUID
        mockMvc.perform(get(LIST_ENDPOINT + "/not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // Negative page
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("page", "-1"))
                .andExpect(status().isBadRequest());

        // Size out of bounds
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("size", "0"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("size", "101"))
                .andExpect(status().isBadRequest());

        // Invalid sortBy / sortDir
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "PASSWORD_HASH"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortDir", "SIDEWAYS"))
                .andExpect(status().isBadRequest());

        // Search exceeding 100 chars
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "A".repeat(101)))
                .andExpect(status().isBadRequest());

        // CUSTOM without dates & non-CUSTOM with dates & invalid timezone
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-31")
                        .param("toDate", "2026-12-01"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "ALL_TIME")
                        .param("fromDate", "2026-12-01"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("timezone", "Invalid/Zone"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void enforcesOwnershipAndAccountIsolationWith404() throws Exception {
        User owner = createUser("owner");
        User other = createUser("other");
        TradingAccount ownerAccount = createAccount(owner, "Owner USD", "USD", false);
        TradingAccount secondAccount = createAccount(owner, "Owner EUR", "EUR", false);
        TradingAccount otherAccount = createAccount(other, "Other USD", "USD", false);

        Trade ownerTrade = createClosedTrade(
                owner, ownerAccount, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "1.0700", "100", "1.00", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), Instant.parse("2026-12-10T12:00:00Z"), "Owner note"
        );
        createClosedTrade(
                owner, secondAccount, null, 1L, "GBPUSD", AssetClass.FOREX, TradeSide.SELL,
                "1.2700", "1.2600", "100", "1.00", "0.00", "10.00",
                Instant.parse("2026-12-10T10:00:00Z"), Instant.parse("2026-12-10T12:00:00Z"), "Second note"
        );
        Trade otherTrade = createClosedTrade(
                other, otherAccount, null, 1L, "XAUUSD", AssetClass.COMMODITY, TradeSide.BUY,
                "2000.00", "2010.00", "1", "0.50", "0.00", "5.00",
                Instant.parse("2026-12-10T10:00:00Z"), Instant.parse("2026-12-10T12:00:00Z"), "Other note"
        );

        String ownerToken = bearerToken(owner);

        // Other user's account -> 404
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .param("accountId", otherAccount.getId().toString()))
                .andExpect(status().isNotFound());

        // Non-existent account -> 404
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .param("accountId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());

        // Other user's trade -> 404
        mockMvc.perform(get(LIST_ENDPOINT + "/" + otherTrade.getId())
                        .header(HttpHeaders.AUTHORIZATION, ownerToken))
                .andExpect(status().isNotFound());

        // Non-existent trade -> 404
        mockMvc.perform(get(LIST_ENDPOINT + "/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, ownerToken))
                .andExpect(status().isNotFound());

        // Owner's account only returns ownerAccount's trades (not secondAccount)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .param("accountId", ownerAccount.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(ownerAccount.getId().toString()))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.trades[0].id").value(ownerTrade.getId().toString()))
                .andExpect(jsonPath("$.trades[0].instrument").value("EURUSD"));
    }

    @Test
    void defaultsToAllTimeTradeNumberDescAndPaginatesCorrectly() throws Exception {
        User user = createUser("paging");
        TradingAccount account = createAccount(user, "Real", "USD", false);

        for (long i = 1; i <= 12; i++) {
            createClosedTrade(
                    user, account, null, i, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                    "1.0600", "1.0650", "1000", "0.80", "0.00", "10.00",
                    Instant.parse("2026-12-01T08:00:00Z").plusSeconds(i * 3600),
                    Instant.parse("2026-12-01T09:00:00Z").plusSeconds(i * 3600),
                    null
            );
        }

        String token = bearerToken(user);

        // Page 0 defaults: size 10, ALL_TIME, TRADE_NUMBER DESC
        MvcResult page0Result = mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.dateRange").value("ALL_TIME"))
                .andExpect(jsonPath("$.period.timezone").value("UTC"))
                .andExpect(jsonPath("$.sortBy").value("TRADE_NUMBER"))
                .andExpect(jsonPath("$.sortDir").value("DESC"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.accountArchived").value(false))
                .andReturn();

        JsonNode page0 = objectMapper.readTree(page0Result.getResponse().getContentAsString());
        assertEquals(10, page0.get("trades").size());
        assertEquals(12L, page0.get("trades").get(0).get("tradeNumber").asLong());
        assertEquals(3L, page0.get("trades").get(9).get("tradeNumber").asLong());

        // Page 1 has remaining 2 trades (#2, #1)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("page", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades.length()").value(2))
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(2))
                .andExpect(jsonPath("$.trades[1].tradeNumber").value(1));

        // Out-of-range page returns empty array with accurate totals
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("page", "5")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.trades.length()").value(0));
    }

    @Test
    void searchSupportsInstrumentSubstringTradeNumberAndEscapesWildcards() throws Exception {
        User user = createUser("search");
        TradingAccount account = createAccount(user, "Real", "USD", false);

        createClosedTrade(
                user, account, null, 2L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "1.0650", "100", "0.50", "0.00", "10.00",
                Instant.parse("2026-12-10T08:00:00Z"), Instant.parse("2026-12-10T09:00:00Z"), null
        );
        createClosedTrade(
                user, account, null, 12L, "US30", AssetClass.INDEX, TradeSide.SELL,
                "49800.00", "49750.00", "0.10", "0.50", "0.00", "10.00",
                Instant.parse("2026-12-11T08:00:00Z"), Instant.parse("2026-12-11T09:00:00Z"), null
        );
        createClosedTrade(
                user, account, null, 30L, "XAUUSD", AssetClass.COMMODITY, TradeSide.BUY,
                "2030.00", "2040.00", "1.00", "0.50", "0.00", "10.00",
                Instant.parse("2026-12-12T08:00:00Z"), Instant.parse("2026-12-12T09:00:00Z"), null
        );

        String token = bearerToken(user);

        // Case-insensitive instrument match
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "eur"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.trades[0].instrument").value("EURUSD"));

        // Exact tradeNumber with '#' does not match #12
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "#2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(2));

        // Plain numeric matches instrument substring ('US30') AND exact tradeNumber (30)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        // Wildcard characters must be escaped literally
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Malformed / overflow trade number search fails gracefully with 0 results
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "#9999999999999999999999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Blank search treated as null
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("search", "   "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.search").doesNotExist())
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void dateRangeUsesClosedAtForClosedAndOpenedAtForOpenWithTimezoneSupport() throws Exception {
        User user = createUser("dates");
        TradingAccount account = createAccount(user, "Real", "USD", false);

        // Opened in Nov, closed in Dec (2026-12-01T01:00:00Z = 2026-12-01 06:30 IST)
        Trade closedInDec = createClosedTrade(
                user, account, null, 1L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0600", "1.0700", "100", "0.00", "0.00", "10.00",
                Instant.parse("2026-11-28T10:00:00Z"),
                Instant.parse("2026-12-01T01:00:00Z"),
                null
        );

        // OPEN trade opened 2026-12-01T20:00:00Z (= 2026-12-02 01:30 IST)
        Trade openTrade = createOpenTrade(
                user, account, null, 2L, "GBPUSD", AssetClass.FOREX, TradeSide.SELL,
                "1.2700", "100", "1.2750", "1.2600", "0.80", "-0.25", "15.00",
                Instant.parse("2026-12-01T20:00:00Z"), "Still open"
        );

        String token = bearerToken(user);

        // November filter excludes closedInDec (because closedAt is Dec 1)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-11-01")
                        .param("toDate", "2026-11-30")
                        .param("timezone", "UTC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Dec 1 in UTC includes BOTH closedInDec and openTrade
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-01")
                        .param("timezone", "UTC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.trades[0].id").value(openTrade.getId().toString()))
                .andExpect(jsonPath("$.trades[0].tradeDate").value("2026-12-01T20:00:00Z"))
                .andExpect(jsonPath("$.trades[1].id").value(closedInDec.getId().toString()))
                .andExpect(jsonPath("$.trades[1].tradeDate").value("2026-12-01T01:00:00Z"));

        // Dec 1 in Asia/Kolkata excludes openTrade (it falls on Dec 2 in IST)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("dateRange", "CUSTOM")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-01")
                        .param("timezone", "Asia/Kolkata"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.trades[0].id").value(closedInDec.getId().toString()));
    }

    @Test
    void sortingCoversAllAllowListedFieldsAndPlacesNullsLast() throws Exception {
        User user = createUser("sort");
        TradingAccount account = createAccount(user, "Real", "USD", false);
        Strategy alpha = strategyRepository.save(new Strategy(user, "Alpha Breakout", "desc"));
        Strategy zeta = strategyRepository.save(new Strategy(user, "zeta Pullback", "desc"));

        // Trade #1: closed loss (-10.00), strategy zeta
        createClosedTrade(
                user, account, zeta, 1L, "xauusd", AssetClass.COMMODITY, TradeSide.BUY,
                "2000.00", "1990.00", "1.00", "0.00", "0.00", "10.00",
                Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-01T12:00:00Z"), null
        );
        // Trade #2: closed win (+50.00), strategy Alpha
        createClosedTrade(
                user, account, alpha, 2L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                "1.0000", "1.5000", "100.00", "0.00", "0.00", "10.00",
                Instant.parse("2026-12-02T10:00:00Z"), Instant.parse("2026-12-02T12:00:00Z"), null
        );
        // Trade #3: OPEN (null exitPrice, netPnl, rMultiple, strategy)
        createOpenTrade(
                user, account, null, 3L, "AUDUSD", AssetClass.FOREX, TradeSide.SELL,
                "0.6500", "10.00", null, null, "0.50", "0.10", null,
                Instant.parse("2026-12-03T10:00:00Z"), null
        );

        String token = bearerToken(user);

        // Smoke test every allow-listed sort field executes cleanly in ASC & DESC
        for (TradeSortField field : TradeSortField.values()) {
            mockMvc.perform(get(LIST_ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .param("accountId", account.getId().toString())
                            .param("sortBy", field.name())
                            .param("sortDir", "ASC"))
                    .andExpect(status().isOk());

            mockMvc.perform(get(LIST_ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .param("accountId", account.getId().toString())
                            .param("sortBy", field.name())
                            .param("sortDir", "DESC"))
                    .andExpect(status().isOk());
        }

        // NET_PNL DESC: +50 (#2), -10 (#1), NULL (#3 last!)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "NET_PNL")
                        .param("sortDir", "DESC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(2))
                .andExpect(jsonPath("$.trades[1].tradeNumber").value(1))
                .andExpect(jsonPath("$.trades[2].tradeNumber").value(3));

        // NET_PNL ASC: -10 (#1), +50 (#2), NULL (#3 still last!)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "NET_PNL")
                        .param("sortDir", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(1))
                .andExpect(jsonPath("$.trades[1].tradeNumber").value(2))
                .andExpect(jsonPath("$.trades[2].tradeNumber").value(3));

        // STRATEGY ASC (case-insensitive, NULL last): Alpha (#2), zeta (#1), NULL (#3)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "STRATEGY")
                        .param("sortDir", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(2))
                .andExpect(jsonPath("$.trades[1].tradeNumber").value(1))
                .andExpect(jsonPath("$.trades[2].tradeNumber").value(3));

        // INSTRUMENT ASC (case-insensitive): AUDUSD (#3), EURUSD (#2), xauusd (#1)
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "INSTRUMENT")
                        .param("sortDir", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades[0].tradeNumber").value(3))
                .andExpect(jsonPath("$.trades[1].tradeNumber").value(2))
                .andExpect(jsonPath("$.trades[2].tradeNumber").value(1));
    }

    @Test
    void tradeDetailAndArchivedAccountReturnFullExactFields() throws Exception {
        User user = createUser("detail");
        TradingAccount archivedAccount = createAccount(user, "Legacy Funded", "EUR", true);
        Strategy strategy = strategyRepository.save(new Strategy(user, "NY Reversal", "Reversal setup"));

        // Closed trade with negative swap fee (credit) and exact BigDecimal precision
        Trade closed = createClosedTrade(
                user, archivedAccount, strategy, 7L, "EURUSD", AssetClass.FOREX, TradeSide.SELL,
                "1.07000000", "1.06800000", "10000.00000000", "1.5000", "-0.7500", "10.0000",
                Instant.parse("2026-12-20T14:00:00Z"),
                Instant.parse("2026-12-20T16:30:00Z"),
                "Followed the plan."
        );

        String token = bearerToken(user);

        // Archived account list is readable and flags accountArchived=true
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", archivedAccount.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountArchived").value(true))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.totalElements").value(1));

        // Detail endpoint returns all stored fields with exact scales
        // grossPnl = (1.07 - 1.068) * 10000 = 20.0000
        // netPnl = 20.0000 - 1.5000 - (-0.7500) = 19.2500
        // rMultiple = 19.2500 / 10.0000 = 1.9250
        mockMvc.perform(get(LIST_ENDPOINT + "/" + closed.getId())
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(closed.getId().toString()))
                .andExpect(jsonPath("$.accountId").value(archivedAccount.getId().toString()))
                .andExpect(jsonPath("$.accountName").value("Legacy Funded"))
                .andExpect(jsonPath("$.accountArchived").value(true))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.tradeNumber").value(7))
                .andExpect(jsonPath("$.instrument").value("EURUSD"))
                .andExpect(jsonPath("$.assetClass").value("FOREX"))
                .andExpect(jsonPath("$.side").value("SELL"))
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.strategyId").value(strategy.getId().toString()))
                .andExpect(jsonPath("$.strategyName").value("NY Reversal"))
                .andExpect(jsonPath("$.entryPrice").value("1.07000000"))
                .andExpect(jsonPath("$.exitPrice").value("1.06800000"))
                .andExpect(jsonPath("$.quantity").value("10000.00000000"))
                .andExpect(jsonPath("$.fees").value("1.5000"))
                .andExpect(jsonPath("$.swapFee").value("-0.7500"))
                .andExpect(jsonPath("$.plannedRisk").value("10.0000"))
                .andExpect(jsonPath("$.grossPnl").value("20.0000"))
                .andExpect(jsonPath("$.netPnl").value("19.2500"))
                .andExpect(jsonPath("$.rMultiple").value("1.9250"))
                .andExpect(jsonPath("$.openedAt").value("2026-12-20T14:00:00Z"))
                .andExpect(jsonPath("$.closedAt").value("2026-12-20T16:30:00Z"))
                .andExpect(jsonPath("$.tradeDate").value("2026-12-20T16:30:00Z"))
                .andExpect(jsonPath("$.notes").value("Followed the plan."))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
    }

    @Test
    void listAndDetailQueriesAvoidNPlusOneQueries() throws Exception {
        User user = createUser("nplusone");
        TradingAccount account = createAccount(user, "Real", "USD", false);
        Strategy s1 = strategyRepository.save(new Strategy(user, "S1", null));
        Strategy s2 = strategyRepository.save(new Strategy(user, "S2", null));

        Trade first = null;
        for (long i = 1; i <= 6; i++) {
            Trade t = createClosedTrade(
                    user, account, i % 2 == 0 ? s1 : s2, i, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                    "1.0600", "1.0650", "100", "0.50", "0.00", "5.00",
                    Instant.parse("2026-12-10T08:00:00Z").plusSeconds(i * 60),
                    Instant.parse("2026-12-10T09:00:00Z").plusSeconds(i * 60),
                    null
            );
            if (first == null) {
                first = t;
            }
        }

        String token = bearerToken(user);
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        // List query: 1 account lookup + 1 count query + 1 fetch-joined data query = 3 SQL statements max
        mockMvc.perform(get(LIST_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .param("accountId", account.getId().toString())
                        .param("sortBy", "STRATEGY")
                        .param("sortDir", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trades.length()").value(6));

        long listStatements = stats.getPrepareStatementCount();
        assertTrue(listStatements <= 3, "Expected <= 3 SQL statements for list query, got " + listStatements);

        stats.clear();
        // Detail query: 1 fetch-joined select
        mockMvc.perform(get(LIST_ENDPOINT + "/" + first.getId())
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategyName").value("S2"));

        long detailStatements = stats.getPrepareStatementCount();
        assertEquals(1, detailStatements, "Expected exactly 1 SQL statement for detail query, got " + detailStatements);
    }

    @Test
    @SuppressWarnings("unchecked")
    void openApiSpecDefinesPhase1TradesEndpoints() throws Exception {
        MvcResult result = mockMvc.perform(get("/docs/trade-journal-backend.yaml"))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, Object> spec = new Yaml().load(result.getResponse().getContentAsString());
        assertNotNull(spec);
        Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
        assertTrue(paths.containsKey("/api/v1/trades"));
        assertTrue(paths.containsKey("/api/v1/trades/{tradeId}"));
        assertTrue(paths.containsKey("/api/v1/trades/export"));

        Map<String, Object> components = (Map<String, Object>) spec.get("components");
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        assertTrue(schemas.containsKey("TradesPageResponse"));
        assertTrue(schemas.containsKey("TradeListItem"));
        assertTrue(schemas.containsKey("TradeDetailResponse"));
        assertTrue(schemas.containsKey("TradeSortField"));
        assertTrue(schemas.containsKey("TradeSortDirection"));
    }

    private User createUser(String suffix) {
        String email = "trades-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "Trade",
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
                "Test Broker",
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
                user,
                account,
                strategy,
                tradeNumber,
                instrument,
                assetClass,
                side,
                new BigDecimal(entryPrice),
                new BigDecimal(quantity),
                null,
                null,
                new BigDecimal(fees),
                new BigDecimal(swapFee),
                plannedRisk != null ? new BigDecimal(plannedRisk) : null,
                openedAt,
                notes
        );
        trade.close(new BigDecimal(exitPrice), closedAt);
        return tradeRepository.save(trade);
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
        Trade trade = new Trade(
                user,
                account,
                strategy,
                tradeNumber,
                instrument,
                assetClass,
                side,
                new BigDecimal(entryPrice),
                new BigDecimal(quantity),
                stopLoss != null ? new BigDecimal(stopLoss) : null,
                takeProfit != null ? new BigDecimal(takeProfit) : null,
                new BigDecimal(fees),
                new BigDecimal(swapFee),
                plannedRisk != null ? new BigDecimal(plannedRisk) : null,
                openedAt,
                notes
        );
        return tradeRepository.save(trade);
    }

    private String bearerToken(User user) {
        return "Bearer " + jwtService.generateAccessToken(user);
    }
}
