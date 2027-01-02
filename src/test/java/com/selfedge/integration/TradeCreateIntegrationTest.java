package com.selfedge.integration;

import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradeStatus;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TradeCreateIntegrationTest {

    private static final String BASE_ENDPOINT = "/api/v1/trades";
    private static final Pattern ID_PATTERN = Pattern.compile("\"id\":\"([^\"]+)\"");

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
        jdbcTemplate.update("DELETE FROM trade_screenshots");
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM strategies");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void unauthenticatedPostReturns401() throws Exception {
        mockMvc.perform(post(BASE_ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void createsMinimalOpenTradeWithAllOptionalFieldsNull() throws Exception {
        User owner = createUser("open-min");
        User other = createUser("open-other");
        TradingAccount account = createAccount(owner, "Solo USD", "USD", false);

        // Only the 5 required fields supplied (+ untrusted userId/tradeNumber which must be ignored)
        String body = """
                {
                  "accountId": "%s",
                  "userId": "%s",
                  "tradeNumber": 999,
                  "instrument": "  EURUSD  ",
                  "side": "BUY",
                  "status": "OPEN",
                  "quantity": 1000
                }
                """.formatted(account.getId(), other.getId());

        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/api/v1/trades/")))
                .andExpect(jsonPath("$.accountId").value(account.getId().toString()))
                .andExpect(jsonPath("$.tradeNumber").value(1))
                .andExpect(jsonPath("$.instrument").value("EURUSD"))
                .andExpect(jsonPath("$.assetClass").value("FOREX"))
                .andExpect(jsonPath("$.side").value("BUY"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.quantity").value("1000.00000000"))
                .andExpect(jsonPath("$.entryPrice").value(nullValue()))
                .andExpect(jsonPath("$.exitPrice").value(nullValue()))
                .andExpect(jsonPath("$.openedAt").value(nullValue()))
                .andExpect(jsonPath("$.closedAt").value(nullValue()))
                .andExpect(jsonPath("$.tradeDate").value(nullValue()))
                .andExpect(jsonPath("$.fees").value(nullValue()))
                .andExpect(jsonPath("$.swapFee").value(nullValue()))
                .andExpect(jsonPath("$.grossPnl").value(nullValue()))
                .andExpect(jsonPath("$.netPnl").value(nullValue()))
                .andExpect(jsonPath("$.rMultiple").value(nullValue()));

        Trade saved = tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(
                owner.getId(), account.getId()
        ).get(0);
        assertEquals(owner.getId(), saved.getUser().getId());
        assertNull(saved.getEntryPrice());
        assertNull(saved.getOpenedAt());
        assertNull(saved.getFees());
        assertNull(saved.getSwapFee());
    }

    @Test
    void preservesExplicitZeroFeesAndNegativeSwapFeeDistinctFromNull() throws Exception {
        User owner = createUser("fees-zero");
        TradingAccount account = createAccount(owner, "Fees USD", "USD", false);
        String token = bearerToken(owner);

        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "XAUUSD",
                                  "side": "SELL",
                                  "status": "OPEN",
                                  "quantity": 1,
                                  "fees": 0,
                                  "swapFee": 0
                                }
                                """.formatted(account.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fees").value("0.0000"))
                .andExpect(jsonPath("$.swapFee").value("0.0000"))
                .andExpect(jsonPath("$.assetClass").value("COMMODITY"));

        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "OPEN",
                                  "quantity": 100,
                                  "fees": 2.50,
                                  "swapFee": -1.75
                                }
                                """.formatted(account.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fees").value("2.5000"))
                .andExpect(jsonPath("$.swapFee").value("-1.7500"));
    }

    @Test
    void createsClosedTradesWithAllNullAndEachSingleOptionalClosingFieldIndependently() throws Exception {
        User owner = createUser("closed-indep");
        TradingAccount account = createAccount(owner, "Closed USD", "USD", false);
        String token = bearerToken(owner);
        String accId = account.getId().toString();

        // All 5 closing fields NULL
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"BTCUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1}".formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tradeNumber").value(1))
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.exitPrice").value(nullValue()))
                .andExpect(jsonPath("$.closedAt").value(nullValue()))
                .andExpect(jsonPath("$.grossPnl").value(nullValue()))
                .andExpect(jsonPath("$.netPnl").value(nullValue()))
                .andExpect(jsonPath("$.rMultiple").value(nullValue()));

        // Only exitPrice
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"BTCUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"exitPrice\":91000}".formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.exitPrice").value("91000.00000000"))
                .andExpect(jsonPath("$.closedAt").value(nullValue()))
                .andExpect(jsonPath("$.grossPnl").value(nullValue()));

        // Only closedAt
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"BTCUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"closedAt\":\"2026-12-10T12:00:00Z\"}".formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.closedAt").value("2026-12-10T12:00:00Z"))
                .andExpect(jsonPath("$.exitPrice").value(nullValue()));

        // Only grossPnl (negative)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"BTCUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"grossPnl\":-123.4567}".formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grossPnl").value("-123.4567"))
                .andExpect(jsonPath("$.netPnl").value(nullValue()));

        // Only netPnl (negative)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"BTCUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"netPnl\":-130.0000}".formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.netPnl").value("-130.0000"))
                .andExpect(jsonPath("$.grossPnl").value(nullValue()));

        // Only rMultiple (negative)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"CUSTOMXYZ\",\"side\":\"SELL\",\"status\":\"CLOSED\",\"quantity\":2,\"rMultiple\":-1.7500}".formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assetClass").value("OTHER"))
                .andExpect(jsonPath("$.rMultiple").value("-1.7500"))
                .andExpect(jsonPath("$.netPnl").value(nullValue()));
    }

    @Test
    void rejectsOpenClosingFieldsMissingRequiredFieldsAndInvalidValuesWithoutAllocatingTradeNumber() throws Exception {
        User owner = createUser("val");
        TradingAccount account = createAccount(owner, "Val USD", "USD", false);
        String token = bearerToken(owner);
        String accId = account.getId().toString();

        // Missing required accountId, status, quantity
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instrument\":\"EURUSD\",\"side\":\"BUY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.length()").value(3));

        // Zero and negative quantity
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":0}".formatted(accId)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":-1}".formatted(accId)))
                .andExpect(status().isBadRequest());

        // OPEN rejects each of the 5 closing fields individually
        for (String extra : List.of(
                "\"exitPrice\":1.09",
                "\"closedAt\":\"2026-12-10T12:00:00Z\"",
                "\"grossPnl\":10.00",
                "\"netPnl\":9.00",
                "\"rMultiple\":1.50"
        )) {
            mockMvc.perform(post(BASE_ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":1,%s}".formatted(accId, extra)))
                    .andExpect(status().isBadRequest());
        }

        // CLOSED rejects closedAt < openedAt when both provided
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "openedAt": "2026-12-10T12:00:00Z",
                                  "closedAt": "2026-12-10T10:00:00Z"
                                }
                                """.formatted(accId)))
                .andExpect(status().isBadRequest());

        // Counter must remain 1
        assertEquals(1L, tradingAccountRepository.findById(account.getId()).orElseThrow().getNextTradeNumber());
    }

    @Test
    void enforcesOwnershipAndArchivedAccountRules() throws Exception {
        User owner = createUser("sec-owner");
        User other = createUser("sec-other");
        TradingAccount ownerActive = createAccount(owner, "Active", "USD", false);
        TradingAccount ownerArchived = createAccount(owner, "Archived", "USD", true);
        TradingAccount otherAccount = createAccount(other, "Other", "USD", true);
        Strategy otherStrategy = strategyRepository.save(new Strategy(other, "Secret", null));
        String token = bearerToken(owner);

        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":1}".formatted(otherAccount.getId())))
                .andExpect(status().isNotFound());

        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"strategyId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":1}".formatted(ownerActive.getId(), otherStrategy.getId())))
                .andExpect(status().isNotFound());

        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":1}".formatted(ownerArchived.getId())))
                .andExpect(status().isConflict());

        assertEquals(1L, tradingAccountRepository.findById(ownerArchived.getId()).orElseThrow().getNextTradeNumber());
    }

    @Test
    void concurrentCreationsAllocateUniqueSequentialTradeNumbers() throws Exception {
        User owner = createUser("concurrent");
        TradingAccount account = createAccount(owner, "Concurrent USD", "USD", false);
        String token = bearerToken(owner);
        int count = 6;

        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < count; i++) {
                Callable<Integer> task = () -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    String body = """
                            {
                              "accountId": "%s",
                              "instrument": "EURUSD",
                              "side": "BUY",
                              "status": "OPEN",
                              "quantity": 1
                            }
                            """.formatted(account.getId());
                    return mockMvc.perform(post(BASE_ENDPOINT)
                                    .header(HttpHeaders.AUTHORIZATION, token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                };
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<Integer> future : futures) {
                assertEquals(201, future.get(15, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        List<Trade> saved = tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(
                owner.getId(), account.getId()
        );
        Set<Long> numbers = saved.stream().map(Trade::getTradeNumber).collect(Collectors.toSet());
        assertEquals(Set.of(1L, 2L, 3L, 4L, 5L, 6L), numbers);
    }

    @Test
    void supportsAttachingEntryAndExitScreenshotsToMinimalTrade() throws Exception {
        User owner = createUser("ss-owner");
        TradingAccount account = createAccount(owner, "SS USD", "USD", false);
        String token = bearerToken(owner);

        MvcResult created = mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"%s\",\"instrument\":\"XAUUSD\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":1}".formatted(account.getId())))
                .andExpect(status().isCreated())
                .andReturn();

        Matcher matcher = ID_PATTERN.matcher(created.getResponse().getContentAsString());
        assertTrue(matcher.find());
        String tradeId = matcher.group(1);

        byte[] png = createMinimalPng();
        MockMultipartFile entryFile = new MockMultipartFile("files", "entry.png", "image/png", png);
        MockMultipartFile exitFile = new MockMultipartFile("files", "exit.png", "image/png", png);

        mockMvc.perform(multipart(BASE_ENDPOINT + "/" + tradeId + "/screenshots")
                        .file(entryFile).param("category", "ENTRY").param("timeframe", "15m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryTotal").value(1));

        mockMvc.perform(multipart(BASE_ENDPOINT + "/" + tradeId + "/screenshots")
                        .file(exitFile).param("category", "EXIT").param("timeframe", "1H")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryTotal").value(1))
                .andExpect(jsonPath("$.exitTotal").value(1));
    }

    @Test
    void legacyCloseGuardsNullEntryPriceAndWorksWithManualClose() {
        User owner = createUser("legacy-close");
        TradingAccount account = createAccount(owner, "Legacy USD", "USD", false);

        Trade noEntry = new Trade(
                owner, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null
        );
        // Formula close requires entryPrice -> explicit IllegalStateException (never NPE)
        try {
            noEntry.close(new BigDecimal("110"), Instant.parse("2026-12-10T12:00:00Z"));
            throw new AssertionError("Expected IllegalStateException");
        } catch (IllegalStateException ex) {
            assertTrue(ex.getMessage().contains("entryPrice"));
        }

        // Manual close accepts all nulls without NPE
        noEntry.closeWithManualMetrics(null, null, null, null, null);
        assertEquals(TradeStatus.CLOSED, noEntry.getStatus());
        assertNull(noEntry.getGrossPnl());
        assertNull(noEntry.getNetPnl());
        assertNull(noEntry.getRMultiple());
    }

    @Test
    void persistsOptionalStopLossAndTakeProfitAndClassifiesStockOnCreate() throws Exception {
        User owner = createUser("sltp");
        TradingAccount account = createAccount(owner, "SLTP USD", "USD", false);
        String token = bearerToken(owner);
        String accId = account.getId().toString();

        // Both omitted -> NULL; AAPL classifies as STOCK
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "aapl",
                                  "side": "BUY",
                                  "status": "OPEN",
                                  "quantity": 10
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assetClass").value("STOCK"))
                .andExpect(jsonPath("$.stopLoss").value(nullValue()))
                .andExpect(jsonPath("$.takeProfit").value(nullValue()));

        // Only stopLoss supplied (OPEN)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "MSFT",
                                  "side": "BUY",
                                  "status": "OPEN",
                                  "quantity": 5,
                                  "stopLoss": 395.12345678
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assetClass").value("STOCK"))
                .andExpect(jsonPath("$.stopLoss").value("395.12345678"))
                .andExpect(jsonPath("$.takeProfit").value(nullValue()));

        // Only takeProfit supplied (OPEN)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "NVDA",
                                  "side": "BUY",
                                  "status": "OPEN",
                                  "quantity": 2,
                                  "takeProfit": 150.500000000
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assetClass").value("STOCK"))
                .andExpect(jsonPath("$.stopLoss").value(nullValue()))
                .andExpect(jsonPath("$.takeProfit").value("150.50000000"));

        // Both supplied on CLOSED trade + manual assetClass preserved on unrelated PATCH
        MvcResult bothResult = mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "TSLA",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "stopLoss": 240.25,
                                  "takeProfit": 280.75
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stopLoss").value("240.25000000"))
                .andExpect(jsonPath("$.takeProfit").value("280.75000000"))
                .andReturn();

        Matcher m = ID_PATTERN.matcher(bothResult.getResponse().getContentAsString());
        assertTrue(m.find());
        String tradeId = m.group(1);

        // Manually override assetClass to OTHER, then update notes -> OTHER must stay intact
        mockMvc.perform(patch(BASE_ENDPOINT + "/" + tradeId)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assetClass\":\"OTHER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assetClass").value("OTHER"));

        mockMvc.perform(patch(BASE_ENDPOINT + "/" + tradeId)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"keep assetClass\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assetClass").value("OTHER"))
                .andExpect(jsonPath("$.notes").value("keep assetClass"));

        // Zero / negative / excess precision SL & TP rejected
        for (String bad : List.of(
                "\"stopLoss\":0",
                "\"stopLoss\":-5",
                "\"stopLoss\":1.123456789",
                "\"takeProfit\":0",
                "\"takeProfit\":-1",
                "\"takeProfit\":1.123456789"
        )) {
            mockMvc.perform(post(BASE_ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"accountId\":\"%s\",\"instrument\":\"AAPL\",\"side\":\"BUY\",\"status\":\"OPEN\",\"quantity\":1,%s}".formatted(accId, bad)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void enforcesStrictDecimalPrecisionAcrossAllNumericFieldsOnCreateAndUpdate() throws Exception {
        User owner = createUser("precision");
        TradingAccount account = createAccount(owner, "Prec USD", "USD", false);
        String token = bearerToken(owner);
        String accId = account.getId().toString();

        // Exact max scales + trailing zeros accepted (8 decimals for prices/qty/SL/TP, 4 for money/R)
        // D-02 Case B: 100.1234 - 100.0000 - (-2.1234) = 2.2468 (exact match required when all 4 supplied)
        MvcResult created = mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1.12345678,
                                  "entryPrice": 1.250000000,
                                  "exitPrice": 1.30000000,
                                  "stopLoss": 1.10000001,
                                  "takeProfit": 1.40000002,
                                  "fees": 100.00000,
                                  "swapFee": -2.1234,
                                  "plannedRisk": 50.123400,
                                  "grossPnl": 100.1234,
                                  "netPnl": 2.2468,
                                  "rMultiple": -1.2345
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.quantity").value("1.12345678"))
                .andExpect(jsonPath("$.entryPrice").value("1.25000000"))
                .andExpect(jsonPath("$.fees").value("100.0000"))
                .andExpect(jsonPath("$.swapFee").value("-2.1234"))
                .andExpect(jsonPath("$.plannedRisk").value("50.1234"))
                .andExpect(jsonPath("$.grossPnl").value("100.1234"))
                .andExpect(jsonPath("$.netPnl").value("2.2468"))
                .andExpect(jsonPath("$.rMultiple").value("-1.2345"))
                .andReturn();

        Matcher m = ID_PATTERN.matcher(created.getResponse().getContentAsString());
        assertTrue(m.find());
        String tradeId = m.group(1);

        // Excess non-zero decimal digits rejected on CREATE
        for (String bad : List.of(
                "\"entryPrice\":1.123456789",
                "\"exitPrice\":1.123456789",
                "\"quantity\":1.123456789",
                "\"stopLoss\":1.123456789",
                "\"takeProfit\":1.123456789",
                "\"fees\":1.12345",
                "\"swapFee\":-1.12345",
                "\"plannedRisk\":1.12345",
                "\"grossPnl\":100.12345",
                "\"netPnl\":-100.12345",
                "\"rMultiple\":1.12345"
        )) {
            String qty = bad.startsWith("\"quantity\"") ? "" : ",\"quantity\":1";
            mockMvc.perform(post(BASE_ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\"%s,%s}".formatted(accId, qty, bad)))
                    .andExpect(status().isBadRequest());
        }

        // Excess non-zero decimal digits rejected on PATCH as well
        for (String badPatch : List.of(
                "{\"entryPrice\":1.123456789}",
                "{\"fees\":1.12345}",
                "{\"swapFee\":-1.12345}",
                "{\"plannedRisk\":1.12345}",
                "{\"stopLoss\":1.123456789}",
                "{\"takeProfit\":1.123456789}"
        )) {
            mockMvc.perform(patch(BASE_ENDPOINT + "/" + tradeId)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(badPatch))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void enforcesHybridFinancialCalculationRulesAcrossCasesAToDOnCreate() throws Exception {
        User owner = createUser("hybrid");
        TradingAccount account = createAccount(owner, "Hybrid USD", "USD", false);
        String token = bearerToken(owner);
        String accId = account.getId().toString();

        // Case A: all 3 inputs present, netPnl omitted -> auto-calculated (100 - 5 - 2 = 93)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "grossPnl": 100,
                                  "fees": 5,
                                  "swapFee": 2
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grossPnl").value("100.0000"))
                .andExpect(jsonPath("$.fees").value("5.0000"))
                .andExpect(jsonPath("$.swapFee").value("2.0000"))
                .andExpect(jsonPath("$.netPnl").value("93.0000"));

        // Case A with negative swap credit: 100 - 5 - (-2) = 97
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "grossPnl": 100,
                                  "fees": 5,
                                  "swapFee": -2,
                                  "netPnl": null
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.netPnl").value("97.0000"));

        // Case B match: all 4 values provided and exact match -> accept
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "grossPnl": 100,
                                  "fees": 5,
                                  "swapFee": 2,
                                  "netPnl": 93.0000
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.netPnl").value("93.0000"));

        // Case B mismatch: all 4 values provided, netPnl != gross - fees - swap -> HTTP 400 & no trade number consumed
        long nextBefore = tradingAccountRepository.findById(account.getId()).orElseThrow().getNextTradeNumber();
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "grossPnl": 100,
                                  "fees": 5,
                                  "swapFee": 2,
                                  "netPnl": 90
                                }
                                """.formatted(accId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("93.0000")));
        assertEquals(nextBefore, tradingAccountRepository.findById(account.getId()).orElseThrow().getNextTradeNumber());

        // Case C: partial combinations remain manual (no auto-calc)
        for (String jsonBody : List.of(
                "{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"grossPnl\":100,\"fees\":5,\"netPnl\":93}",
                "{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"grossPnl\":100,\"swapFee\":2,\"netPnl\":93}",
                "{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"fees\":5,\"swapFee\":2,\"netPnl\":93}",
                "{\"accountId\":\"%s\",\"instrument\":\"EURUSD\",\"side\":\"BUY\",\"status\":\"CLOSED\",\"quantity\":1,\"netPnl\":93}"
        )) {
            mockMvc.perform(post(BASE_ENDPOINT)
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(jsonBody.formatted(accId)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.netPnl").value("93.0000"));
        }

        // Case C with explicit zeros vs NULL: 0 - 0 - 0 = 0.0000 (not null)
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1,
                                  "grossPnl": 0,
                                  "fees": 0,
                                  "swapFee": 0
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grossPnl").value("0.0000"))
                .andExpect(jsonPath("$.fees").value("0.0000"))
                .andExpect(jsonPath("$.swapFee").value("0.0000"))
                .andExpect(jsonPath("$.netPnl").value("0.0000"));

        // Case D: all four financial values NULL
        mockMvc.perform(post(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "accountId": "%s",
                                  "instrument": "EURUSD",
                                  "side": "BUY",
                                  "status": "CLOSED",
                                  "quantity": 1
                                }
                                """.formatted(accId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grossPnl").value(nullValue()))
                .andExpect(jsonPath("$.fees").value(nullValue()))
                .andExpect(jsonPath("$.swapFee").value(nullValue()))
                .andExpect(jsonPath("$.netPnl").value(nullValue()));
    }

    private byte[] createMinimalPng() throws Exception {
        BufferedImage img = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private User createUser(String suffix) {
        String email = "trade-create-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "Trade", "Creator", email, "hashed-password", UserRole.USER, Instant.now(), "1.0"
        ));
    }

    private TradingAccount createAccount(User user, String name, String currency, boolean archived) {
        TradingAccount account = new TradingAccount(
                user, name, "Broker", TradingAccountType.LIVE, currency, new BigDecimal("10000.0000")
        );
        if (archived) {
            account.archive();
        }
        return tradingAccountRepository.save(account);
    }

    private String bearerToken(User user) {
        return "Bearer " + jwtService.generateAccessToken(user);
    }
}
