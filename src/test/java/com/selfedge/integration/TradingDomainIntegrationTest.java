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
import org.hibernate.Hibernate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class TradingDomainIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-01T09:30:00Z");
    private static final Instant T1 = Instant.parse("2026-12-02T14:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-03T15:30:00Z");
    private static final Instant T3 = Instant.parse("2026-12-04T16:00:00Z");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private StrategyRepository strategyRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @AfterEach
    void cleanup() {
        tradeRepository.deleteAll();
        strategyRepository.deleteAll();
        tradingAccountRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@domain-test.local'");
    }

    @Test
    void persistsAndRetrievesTradingEntitiesWithExactPrecisionAndTimestamps() {
        User user = createUser("trader@domain-test.local");

        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user,
                "  Interactive Brokers Margin  ",
                "  Interactive Brokers  ",
                TradingAccountType.LIVE,
                "usd",
                new BigDecimal("25000.1234")
        ));
        assertEquals(1L, account.getNextTradeNumber());

        Strategy strategy = strategyRepository.saveAndFlush(new Strategy(
                user,
                "  Opening Range Breakout  ",
                "Buy or sell breakout after the first 15 minutes with volume confirmation."
        ));

        Trade openTrade = new Trade(
                user,
                account,
                strategy,
                1L,
                "  EUR/USD  ",
                AssetClass.FOREX,
                TradeSide.BUY,
                new BigDecimal("1.08451234"),
                new BigDecimal("100000.00000000"),
                new BigDecimal("1.08200000"),
                new BigDecimal("1.09100000"),
                new BigDecimal("7.5000"),
                new BigDecimal("-1.2500"),
                new BigDecimal("251.2345"),
                T0,
                "Clean breakout on London open."
        );
        Trade savedOpen = tradeRepository.saveAndFlush(openTrade);

        // SELL trade: (195.25 - 191.75) * 100 = 350.0000 gross, 350 - 2.50 - 3.00 = 344.5000 net,
        // 344.5000 / 175.0000 = 1.9686 R (HALF_UP from 1.968571...)
        Trade closedTrade = new Trade(
                user,
                account,
                null,
                2L,
                "AAPL",
                AssetClass.STOCK,
                TradeSide.SELL,
                new BigDecimal("195.25000000"),
                new BigDecimal("100.00000000"),
                new BigDecimal("197.00000000"),
                new BigDecimal("190.00000000"),
                new BigDecimal("2.5000"),
                new BigDecimal("3.0000"),
                new BigDecimal("175.0000"),
                T1,
                null
        );
        closedTrade.close(new BigDecimal("191.75000000"), T2);
        Trade savedClosed = tradeRepository.saveAndFlush(closedTrade);

        TradingAccount reloadedAccount = tradingAccountRepository.findByIdAndUserId(account.getId(), user.getId())
                .orElseThrow();
        assertEquals(account.getId(), reloadedAccount.getId());
        assertEquals("Interactive Brokers Margin", reloadedAccount.getName());
        assertEquals("Interactive Brokers", reloadedAccount.getBroker());
        assertEquals("USD", reloadedAccount.getCurrency());
        assertEquals(0, new BigDecimal("25000.1234").compareTo(reloadedAccount.getInitialBalance()));
        assertEquals(1L, reloadedAccount.getNextTradeNumber());
        assertEquals(TradingAccountType.LIVE, reloadedAccount.getAccountType());
        assertFalse(reloadedAccount.isArchived());
        assertNotNull(reloadedAccount.getCreatedAt());
        assertNotNull(reloadedAccount.getUpdatedAt());

        Strategy reloadedStrategy = strategyRepository.findByIdAndUserId(strategy.getId(), user.getId())
                .orElseThrow();
        assertEquals("Opening Range Breakout", reloadedStrategy.getName());
        assertEquals(strategy.getDescription(), reloadedStrategy.getDescription());
        assertFalse(reloadedStrategy.isArchived());

        Trade reloadedOpen = tradeRepository.findByIdAndUserId(savedOpen.getId(), user.getId()).orElseThrow();
        assertEquals(1L, reloadedOpen.getTradeNumber());
        assertEquals("EUR/USD", reloadedOpen.getInstrument());
        assertEquals(AssetClass.FOREX, reloadedOpen.getAssetClass());
        assertEquals(TradeSide.BUY, reloadedOpen.getSide());
        assertEquals(TradeStatus.OPEN, reloadedOpen.getStatus());
        assertEquals(0, new BigDecimal("1.08451234").compareTo(reloadedOpen.getEntryPrice()));
        assertEquals(0, new BigDecimal("100000.00000000").compareTo(reloadedOpen.getQuantity()));
        assertEquals(0, new BigDecimal("1.08200000").compareTo(reloadedOpen.getStopLoss()));
        assertEquals(0, new BigDecimal("1.09100000").compareTo(reloadedOpen.getTakeProfit()));
        assertEquals(0, new BigDecimal("7.5000").compareTo(reloadedOpen.getFees()));
        assertEquals(0, new BigDecimal("-1.2500").compareTo(reloadedOpen.getSwapFee()));
        assertEquals(0, new BigDecimal("251.2345").compareTo(reloadedOpen.getPlannedRisk()));
        assertNull(reloadedOpen.getExitPrice());
        assertNull(reloadedOpen.getClosedAt());
        assertNull(reloadedOpen.getGrossPnl());
        assertNull(reloadedOpen.getNetPnl());
        assertNull(reloadedOpen.getRMultiple());
        assertEquals(T0, reloadedOpen.getOpenedAt());
        assertEquals("Clean breakout on London open.", reloadedOpen.getNotes());
        assertEquals(strategy.getId(), reloadedOpen.getStrategy().getId());
        assertEquals(account.getId(), reloadedOpen.getAccount().getId());
        assertEquals(user.getId(), reloadedOpen.getUser().getId());

        Trade reloadedClosed = tradeRepository.findByIdAndUserId(savedClosed.getId(), user.getId()).orElseThrow();
        assertEquals(2L, reloadedClosed.getTradeNumber());
        assertEquals(TradeStatus.CLOSED, reloadedClosed.getStatus());
        assertNull(reloadedClosed.getStrategy());
        assertEquals(0, new BigDecimal("191.75000000").compareTo(reloadedClosed.getExitPrice()));
        assertEquals(0, new BigDecimal("350.0000").compareTo(reloadedClosed.getGrossPnl()));
        assertEquals(0, new BigDecimal("344.5000").compareTo(reloadedClosed.getNetPnl()));
        assertEquals(0, new BigDecimal("1.9686").compareTo(reloadedClosed.getRMultiple()));
        assertEquals(T1, reloadedClosed.getOpenedAt());
        assertEquals(T2, reloadedClosed.getClosedAt());
    }

    @Test
    void calculatesBuyAndSellPnlWithSignedSwapFeePlannedRiskAndOverflowProtection() {
        User user = createUser("calc@domain-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Calc Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));

        // 1. BUY with positive swapFee (charge) and valid plannedRisk
        // (110 - 100) * 10 = 100.0000 gross; 100 - 2.50 - 1.50 = 96.0000 net; 96 / 50 = 1.9200 R
        Trade buyCharge = new Trade(
                user, account, null, 1L, "SPY", AssetClass.INDEX, TradeSide.BUY,
                new BigDecimal("100"), new BigDecimal("10"), null, null,
                new BigDecimal("2.50"), new BigDecimal("1.50"), new BigDecimal("50"), T0, null
        );
        assertNull(buyCharge.getRMultiple());
        buyCharge.close(new BigDecimal("110"), T1);
        assertEquals(new BigDecimal("100.0000"), buyCharge.getGrossPnl());
        assertEquals(new BigDecimal("96.0000"), buyCharge.getNetPnl());
        assertEquals(new BigDecimal("1.9200"), buyCharge.getRMultiple());

        // 2. SELL with negative swapFee (credit) and valid plannedRisk
        // (200 - 190) * 5 = 50.0000 gross; 50 - 2.00 - (-4.50) = 52.5000 net; 52.50 / 25 = 2.1000 R
        Trade sellCredit = new Trade(
                user, account, null, 2L, "XAUUSD", AssetClass.COMMODITY, TradeSide.SELL,
                new BigDecimal("200"), new BigDecimal("5"), null, null,
                new BigDecimal("2.00"), new BigDecimal("-4.50"), new BigDecimal("25"), T0, null
        );
        sellCredit.close(new BigDecimal("190"), T1);
        assertEquals(new BigDecimal("50.0000"), sellCredit.getGrossPnl());
        assertEquals(new BigDecimal("52.5000"), sellCredit.getNetPnl());
        assertEquals(new BigDecimal("2.1000"), sellCredit.getRMultiple());

        // 3. Zero swapFee + null plannedRisk -> null rMultiple
        Trade nullRisk = new Trade(
                user, account, null, 3L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100"), new BigDecimal("1"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null, T0, null
        );
        nullRisk.close(new BigDecimal("105"), T1);
        assertEquals(new BigDecimal("5.0000"), nullRisk.getGrossPnl());
        assertEquals(new BigDecimal("5.0000"), nullRisk.getNetPnl());
        assertNull(nullRisk.getRMultiple());

        // 4. Zero plannedRisk -> null rMultiple (no divide-by-zero)
        Trade zeroRisk = new Trade(
                user, account, null, 4L, "MSFT", AssetClass.STOCK, TradeSide.SELL,
                new BigDecimal("100"), new BigDecimal("1"), null, null,
                BigDecimal.ZERO, null, BigDecimal.ZERO, T0, null
        );
        zeroRisk.close(new BigDecimal("105"), T1);
        assertEquals(new BigDecimal("-5.0000"), zeroRisk.getGrossPnl());
        assertEquals(new BigDecimal("-5.0000"), zeroRisk.getNetPnl());
        assertNull(zeroRisk.getRMultiple());

        // 5. Rounding HALF_UP verification: (100.00555 - 100) * 1 = 0.00555 -> 0.0056
        // 0.0056 / 0.003 = 1.866666... -> 1.8667
        Trade rounding = new Trade(
                user, account, null, 5L, "EURUSD", AssetClass.FOREX, TradeSide.BUY,
                new BigDecimal("100"), BigDecimal.ONE, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.003"), T0, null
        );
        rounding.close(new BigDecimal("100.00555"), T1);
        assertEquals(new BigDecimal("0.0056"), rounding.getGrossPnl());
        assertEquals(new BigDecimal("0.0056"), rounding.getNetPnl());
        assertEquals(new BigDecimal("1.8667"), rounding.getRMultiple());

        // 6. rMultiple NUMERIC(10,4) overflow rejected cleanly with meaningful message
        Trade overflow = new Trade(
                user, account, null, 6L, "BTCUSD", AssetClass.CRYPTO, TradeSide.BUY,
                new BigDecimal("100"), new BigDecimal("1000"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.0001"), T0, null
        );
        IllegalArgumentException overflowEx = assertThrows(
                IllegalArgumentException.class,
                () -> overflow.close(new BigDecimal("200"), T1)
        );
        assertTrue(overflowEx.getMessage().contains("rMultiple"));
        assertTrue(overflowEx.getMessage().contains("NUMERIC(10,4)"));
        assertEquals(TradeStatus.OPEN, overflow.getStatus());
        assertNull(overflow.getRMultiple());
    }

    @Test
    void normalizesBigDecimalScalesHalfUpForInMemoryAndPersistedConsistency() {
        User user = createUser("scale@domain-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Scale Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));

        // Excess non-zero decimal precision must be strictly rejected (no silent HALF_UP rounding)
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        new BigDecimal("0.000000004"), BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        new BigDecimal("100.000000005"), BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        BigDecimal.TEN, new BigDecimal("10.000000004"), null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, new BigDecimal("99.000000005"), null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, new BigDecimal("105.000000005"), null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, new BigDecimal("1.23456"), null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, new BigDecimal("-0.55555"), null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, new BigDecimal("50.00005"), T0, null));

        // Exact max-scale values and trailing zeros beyond scale are accepted verbatim
        Trade trade = new Trade(
                user, account, null, 1L, "EUR/USD", AssetClass.FOREX, TradeSide.BUY,
                new BigDecimal("100.00000001"),
                new BigDecimal("10.000000000"),
                new BigDecimal("99.00000001"),
                new BigDecimal("105.000000010"),
                new BigDecimal("1.2346"),
                new BigDecimal("-0.5556"),
                new BigDecimal("50.00010"),
                T0, null
        );
        assertEquals(new BigDecimal("100.00000001"), trade.getEntryPrice());
        assertEquals(new BigDecimal("10.00000000"), trade.getQuantity());
        assertEquals(new BigDecimal("99.00000001"), trade.getStopLoss());
        assertEquals(new BigDecimal("105.00000001"), trade.getTakeProfit());
        assertEquals(new BigDecimal("1.2346"), trade.getFees());
        assertEquals(new BigDecimal("-0.5556"), trade.getSwapFee());
        assertEquals(new BigDecimal("50.0001"), trade.getPlannedRisk());

        // exitPrice with excess decimal digits is strictly rejected
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("0.000000004"), T1));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("102.000000005"), T1));
        assertEquals(TradeStatus.OPEN, trade.getStatus());

        // Legacy formula close accepts exact-scale / trailing-zero exitPrice and keeps DB consistency
        // gross = (102.00000001 - 100.00000001) * 10 = 20.0000
        // net = 20.0000 - 1.2346 - (-0.5556) = 19.3210
        // rMultiple = 19.3210 / 50.0001 = 0.386419... -> 0.3864
        trade.close(new BigDecimal("102.000000010"), T1);
        assertEquals(new BigDecimal("102.00000001"), trade.getExitPrice());
        assertEquals(new BigDecimal("20.0000"), trade.getGrossPnl());
        assertEquals(new BigDecimal("19.3210"), trade.getNetPnl());
        assertEquals(new BigDecimal("0.3864"), trade.getRMultiple());

        Trade saved = tradeRepository.saveAndFlush(trade);
        Trade reloaded = tradeRepository.findByIdAndUserId(saved.getId(), user.getId()).orElseThrow();
        assertEquals(0, trade.getEntryPrice().compareTo(reloaded.getEntryPrice()));
        assertEquals(0, trade.getExitPrice().compareTo(reloaded.getExitPrice()));
        assertEquals(0, trade.getQuantity().compareTo(reloaded.getQuantity()));
        assertEquals(0, trade.getFees().compareTo(reloaded.getFees()));
        assertEquals(0, trade.getSwapFee().compareTo(reloaded.getSwapFee()));
        assertEquals(0, trade.getPlannedRisk().compareTo(reloaded.getPlannedRisk()));
        assertEquals(0, trade.getGrossPnl().compareTo(reloaded.getGrossPnl()));
        assertEquals(0, trade.getNetPnl().compareTo(reloaded.getNetPnl()));
        assertEquals(0, trade.getRMultiple().compareTo(reloaded.getRMultiple()));
    }

    @Test
    void enforcesNegativeRMultipleAndPrecisionBoundaries() {
        User user = createUser("bounds@domain-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Bounds Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));

        // Negative rMultiple on losing closed trade with positive plannedRisk
        Trade loser = new Trade(
                user, account, null, 1L, "A".repeat(32), AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100"), new BigDecimal("10"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100"), T0, null
        );
        loser.close(new BigDecimal("95"), T1);
        assertEquals(new BigDecimal("-50.0000"), loser.getGrossPnl());
        assertEquals(new BigDecimal("-50.0000"), loser.getNetPnl());
        assertEquals(new BigDecimal("-0.5000"), loser.getRMultiple());

        // Instrument length 33 rejected
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 2L, "A".repeat(33), AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.ONE, BigDecimal.ONE, null, null, null, null, null, T0, null));

        // Exact rMultiple NUMERIC(10,4) upper boundary accepted (999999.9999)
        Trade maxR = new Trade(
                user, account, null, 3L, "MAXR", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("1"), new BigDecimal("1"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1.0000"), T0, null
        );
        maxR.close(new BigDecimal("1000000.9999"), T1);
        assertEquals(new BigDecimal("999999.9999"), maxR.getNetPnl());
        assertEquals(new BigDecimal("999999.9999"), maxR.getRMultiple());

        // Just above rMultiple boundary rejected (1000000.0000)
        Trade overMaxR = new Trade(
                user, account, null, 4L, "OVER", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("1"), new BigDecimal("1"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1.0000"), T0, null
        );
        assertThrows(IllegalArgumentException.class, () ->
                overMaxR.close(new BigDecimal("1000001.0000"), T1));

        // grossPnl NUMERIC(19,4) overflow rejected cleanly
        Trade overGross = new Trade(
                user, account, null, 5L, "HUGE", AssetClass.CRYPTO, TradeSide.BUY,
                new BigDecimal("1"), new BigDecimal("100000"), null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null, T0, null
        );
        IllegalArgumentException grossOverflow = assertThrows(
                IllegalArgumentException.class,
                () -> overGross.close(new BigDecimal("20000000000"), T1)
        );
        assertTrue(grossOverflow.getMessage().contains("grossPnl"));
        assertTrue(grossOverflow.getMessage().contains("NUMERIC(19,4)"));
    }

    @Test
    void enforcesOpenTradeLifecycleAndAccountCounterOnUpdateCallbacks() {
        User user = createUser("callbacks@domain-test.local");
        TradingAccount account = new TradingAccount(
                user, "Callback Account", null, TradingAccountType.LIVE, "USD", new BigDecimal("5000")
        );

        // TradingAccount.onUpdate() rejects nextTradeNumber < 1
        ReflectionTestUtils.setField(account, "nextTradeNumber", 0L);
        assertThrows(IllegalStateException.class, () -> ReflectionTestUtils.invokeMethod(account, "onUpdate"));
        ReflectionTestUtils.setField(account, "nextTradeNumber", -3L);
        assertThrows(IllegalStateException.class, () -> ReflectionTestUtils.invokeMethod(account, "onUpdate"));
        ReflectionTestUtils.setField(account, "nextTradeNumber", 1L);
        ReflectionTestUtils.invokeMethod(account, "onUpdate");

        // Trade.onUpdate() rejects any realized closing field while OPEN
        List<Object[]> forbiddenFields = List.of(
                new Object[]{"exitPrice", new BigDecimal("110.00000000")},
                new Object[]{"closedAt", T1},
                new Object[]{"grossPnl", new BigDecimal("10.0000")},
                new Object[]{"netPnl", new BigDecimal("10.0000")},
                new Object[]{"rMultiple", new BigDecimal("1.0000")}
        );
        for (Object[] fieldCase : forbiddenFields) {
            Trade openTrade = new Trade(
                    user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                    new BigDecimal("100"), BigDecimal.ONE, null, null, null, null, null, T0, null
            );
            ReflectionTestUtils.setField(openTrade, (String) fieldCase[0], fieldCase[1]);
            assertThrows(
                    IllegalStateException.class,
                    () -> ReflectionTestUtils.invokeMethod(openTrade, "onUpdate"),
                    "Expected onUpdate() to reject OPEN trade with " + fieldCase[0]
            );
        }
    }

    @Test
    void persistsDefaultsAndSupportsPessimisticLockAccountCounterAllocation() {
        User user = createUser("defaults@domain-test.local");
        TradingAccount account = new TradingAccount(
                user, "Zero Defaults", null, TradingAccountType.PAPER, null, null
        );
        assertEquals(new BigDecimal("0.0000"), account.getInitialBalance());
        assertEquals("USD", account.getCurrency());
        assertEquals(1L, account.getNextTradeNumber());
        account = tradingAccountRepository.saveAndFlush(account);

        UUID accountId = account.getId();
        UUID userId = user.getId();

        // Verify pessimistic write lock finder works inside a transaction and increments counter
        Long allocated = transactionTemplate.execute(status -> {
            TradingAccount locked = tradingAccountRepository.findByIdAndUserIdForUpdate(accountId, userId)
                    .orElseThrow();
            long num = locked.allocateNextTradeNumber();
            tradingAccountRepository.saveAndFlush(locked);
            return num;
        });
        assertEquals(1L, allocated);

        TradingAccount afterAlloc = tradingAccountRepository.findByIdAndUserId(accountId, userId).orElseThrow();
        assertEquals(2L, afterAlloc.getNextTradeNumber());

        // Non-owner cannot lock another user's account
        User otherUser = createUser("other-lock@domain-test.local");
        Optional<TradingAccount> denied = transactionTemplate.execute(status ->
                tradingAccountRepository.findByIdAndUserIdForUpdate(accountId, otherUser.getId())
        );
        assertTrue(denied.isEmpty());

        Trade trade = new Trade(
                user, account, null, allocated, "SPY", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("500"), BigDecimal.ONE,
                null, null, null, null, null, T0, null
        );
        assertNull(trade.getFees());
        assertNull(trade.getSwapFee());
        trade = tradeRepository.saveAndFlush(trade);

        BigDecimal dbBalance = jdbcTemplate.queryForObject(
                "SELECT initial_balance FROM trading_accounts WHERE id = ?", BigDecimal.class, accountId
        );
        Long dbNextTradeNumber = jdbcTemplate.queryForObject(
                "SELECT next_trade_number FROM trading_accounts WHERE id = ?", Long.class, accountId
        );
        BigDecimal dbFees = jdbcTemplate.queryForObject(
                "SELECT fees FROM trades WHERE id = ?", BigDecimal.class, trade.getId()
        );
        BigDecimal dbSwapFee = jdbcTemplate.queryForObject(
                "SELECT swap_fee FROM trades WHERE id = ?", BigDecimal.class, trade.getId()
        );
        assertNotNull(dbBalance);
        assertNull(dbFees);
        assertNull(dbSwapFee);
        assertEquals(2L, dbNextTradeNumber);
        assertEquals(0, new BigDecimal("0.0000").compareTo(dbBalance));
        assertEquals(4, dbBalance.scale());
    }

    @Test
    void persistsAllEnumsAsStrings() {
        User user = createUser("enums@domain-test.local");

        TradingAccount lastAccount = null;
        for (TradingAccountType type : TradingAccountType.values()) {
            lastAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                    user, "Account " + type.name(), "Broker", type, "USD", BigDecimal.ZERO
            ));
            String dbType = jdbcTemplate.queryForObject(
                    "SELECT account_type FROM trading_accounts WHERE id = ?", String.class, lastAccount.getId()
            );
            assertEquals(type.name(), dbType);
        }

        long seq = 1L;
        for (AssetClass assetClass : AssetClass.values()) {
            Trade trade = tradeRepository.saveAndFlush(new Trade(
                    user, lastAccount, null, seq++, "SYM", assetClass, TradeSide.BUY,
                    new BigDecimal("100"), BigDecimal.ONE, null, null, null, null, null, T0, null
            ));
            String dbAssetClass = jdbcTemplate.queryForObject(
                    "SELECT asset_class FROM trades WHERE id = ?", String.class, trade.getId()
            );
            assertEquals(assetClass.name(), dbAssetClass);
        }

        for (TradeSide side : TradeSide.values()) {
            Trade trade = tradeRepository.saveAndFlush(new Trade(
                    user, lastAccount, null, seq++, "SIDE", AssetClass.STOCK, side,
                    new BigDecimal("100"), BigDecimal.ONE, null, null, null, null, null, T0, null
            ));
            String dbSide = jdbcTemplate.queryForObject(
                    "SELECT side FROM trades WHERE id = ?", String.class, trade.getId()
            );
            assertEquals(side.name(), dbSide);
        }

        Trade closedTrade = new Trade(
                user, lastAccount, null, seq, "CLS", AssetClass.STOCK, TradeSide.SELL,
                new BigDecimal("100"), BigDecimal.ONE, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, T0, null
        );
        closedTrade.close(new BigDecimal("95"), T1);
        closedTrade = tradeRepository.saveAndFlush(closedTrade);

        String dbClosedStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM trades WHERE id = ?", String.class, closedTrade.getId()
        );
        assertEquals(TradeStatus.CLOSED.name(), dbClosedStatus);
    }

    @Test
    void enforcesTradeCloseLifecycleAndConstructorValidation() {
        User user = createUser("lifecycle@domain-test.local");
        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Main", "Broker", TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));

        // TradingAccount constructor validation
        assertThrows(IllegalArgumentException.class, () ->
                new TradingAccount(null, "Main", null, TradingAccountType.LIVE, "USD", BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                new TradingAccount(user, "   ", null, TradingAccountType.LIVE, "USD", BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                new TradingAccount(user, "Main", null, null, "USD", BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                new TradingAccount(user, "Main", null, TradingAccountType.LIVE, "US", BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                new TradingAccount(user, "Main", null, TradingAccountType.LIVE, "USD", new BigDecimal("-1")));

        // Strategy constructor validation
        assertThrows(IllegalArgumentException.class, () -> new Strategy(null, "Breakout", null));
        assertThrows(IllegalArgumentException.class, () -> new Strategy(user, "  ", null));

        // Trade constructor validation
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, null, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 0L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "  ", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", null, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, null,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.ZERO, BigDecimal.ONE, null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, new BigDecimal("-1"), null, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ZERO, null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, new BigDecimal("-1"), null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, new BigDecimal("-0.01"), null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        BigDecimal.TEN, BigDecimal.ONE, null, null, null, null, new BigDecimal("-5"), T0, null));
        // V4: openedAt and entryPrice are nullable on OPEN trades
        Trade nullOpenedTrade = new Trade(user, account, null, 1L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                null, BigDecimal.ONE, null, null, null, null, null, null, null);
        assertNull(nullOpenedTrade.getEntryPrice());
        assertNull(nullOpenedTrade.getOpenedAt());

        Trade trade = new Trade(
                user, account, null, 1L, "MSFT", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("400"), BigDecimal.ONE, null, null, null, null, null, T1, null
        );

        assertThrows(IllegalArgumentException.class, () -> trade.close(null, T2));
        assertThrows(IllegalArgumentException.class, () -> trade.close(BigDecimal.ZERO, T2));
        assertThrows(IllegalArgumentException.class, () -> trade.close(new BigDecimal("-10"), T2));
        assertThrows(IllegalArgumentException.class, () -> trade.close(new BigDecimal("410"), null));
        assertThrows(IllegalArgumentException.class, () -> trade.close(new BigDecimal("410"), T0));

        assertEquals(TradeStatus.OPEN, trade.getStatus());
        assertNull(trade.getRMultiple());

        trade.close(new BigDecimal("410"), T2);
        Trade saved = tradeRepository.saveAndFlush(trade);
        assertEquals(TradeStatus.CLOSED, saved.getStatus());
        assertEquals(new BigDecimal("10.0000"), saved.getGrossPnl());
        assertEquals(new BigDecimal("10.0000"), saved.getNetPnl());

        assertThrows(IllegalStateException.class, () -> saved.close(new BigDecimal("420"), T3));
    }

    @Test
    void enforcesUserOwnershipIsolationAcrossDomainRepositoriesAndForeignKeys() {
        User userA = createUser("user-a@domain-test.local");
        User userB = createUser("user-b@domain-test.local");

        TradingAccount accountA = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userA, "A Live", "Broker A", TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));
        TradingAccount accountB = tradingAccountRepository.saveAndFlush(new TradingAccount(
                userB, "B Paper", "Broker B", TradingAccountType.PAPER, "USD", new BigDecimal("5000")
        ));

        Strategy strategyA = strategyRepository.saveAndFlush(new Strategy(userA, "Momentum", "A notes"));
        Strategy strategyB = strategyRepository.saveAndFlush(new Strategy(userB, "Momentum", "B notes"));
        assertThrows(DataIntegrityViolationException.class, () ->
                strategyRepository.saveAndFlush(new Strategy(userA, "Momentum", "Duplicate")));

        Trade tradeA = tradeRepository.saveAndFlush(new Trade(
                userA, accountA, strategyA, 1L, "NVDA", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("120"), new BigDecimal("10"), null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, T0, null
        ));
        tradeRepository.saveAndFlush(new Trade(
                userB, accountB, strategyB, 1L, "MSFT", AssetClass.STOCK, TradeSide.SELL,
                new BigDecimal("410"), new BigDecimal("5"), null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, T1, null
        ));

        assertEquals(Optional.empty(), tradingAccountRepository.findByIdAndUserId(accountA.getId(), userB.getId()));
        assertFalse(tradingAccountRepository.existsByIdAndUserId(accountA.getId(), userB.getId()));
        assertEquals(Optional.empty(), strategyRepository.findByIdAndUserId(strategyA.getId(), userB.getId()));
        assertFalse(strategyRepository.existsByIdAndUserId(strategyA.getId(), userB.getId()));
        assertTrue(strategyRepository.existsByUserIdAndName(userA.getId(), "Momentum"));
        assertFalse(strategyRepository.existsByUserIdAndName(userA.getId(), "NonExistent"));
        assertEquals(Optional.empty(), tradeRepository.findByIdAndUserId(tradeA.getId(), userB.getId()));
        assertTrue(tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(userB.getId(), accountA.getId()).isEmpty());
        assertTrue(tradeRepository.findAllByUserIdAndStrategyIdOrderByOpenedAtDescIdDesc(userB.getId(), strategyA.getId()).isEmpty());
        assertEquals(0, tradeRepository.countByUserIdAndAccountId(userB.getId(), accountA.getId()));
        assertEquals(0, tradeRepository.countByUserIdAndStrategyId(userB.getId(), strategyA.getId()));

        assertEquals(1, tradingAccountRepository.findAllByUserIdOrderByCreatedAtAscIdAsc(userA.getId()).size());
        assertEquals(1, strategyRepository.findAllByUserIdOrderByNameAsc(userA.getId()).size());
        assertEquals(1, tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(userA.getId(), accountA.getId()).size());
        assertEquals(1, tradeRepository.countByUserIdAndAccountId(userA.getId(), accountA.getId()));
        List<Trade> userAStrategyTrades = tradeRepository.findAllByUserIdAndStrategyIdOrderByOpenedAtDescIdDesc(
                userA.getId(), strategyA.getId()
        );
        assertEquals(List.of(tradeA.getId()), userAStrategyTrades.stream().map(Trade::getId).toList());
        assertEquals(1, tradeRepository.countByUserIdAndStrategyId(userA.getId(), strategyA.getId()));

        assertThrows(IllegalArgumentException.class, () ->
                new Trade(userB, accountA, null, 2L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        new BigDecimal("190"), BigDecimal.ONE, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, T2, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(userB, accountB, strategyA, 2L, "AAPL", AssetClass.STOCK, TradeSide.BUY,
                        new BigDecimal("190"), BigDecimal.ONE, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, T2, null));
        assertThrows(IllegalArgumentException.class, () -> tradeA.assignStrategy(strategyB));

        tradeA.assignStrategy(null);
        assertNull(tradeRepository.saveAndFlush(tradeA).getStrategy());
        assertEquals(0, tradeRepository.countByUserIdAndStrategyId(userA.getId(), strategyA.getId()));
    }

    @Test
    void supportsArchiveUnarchiveUpdatedAtAdvancementAndPreservesHistoricalTrades() throws Exception {
        User user = createUser("archive@domain-test.local");

        TradingAccount activeAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Active Live", "Broker", TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));
        TradingAccount archivedAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Old Funded", "Prop Firm", TradingAccountType.FUNDED, "USD", new BigDecimal("50000")
        ));
        Instant initialAccountUpdatedAt = archivedAccount.getUpdatedAt();

        Trade historicalTrade = tradeRepository.saveAndFlush(new Trade(
                user, archivedAccount, null, 1L, "ES", AssetClass.FUTURES, TradeSide.BUY,
                new BigDecimal("5800"), BigDecimal.ONE, null, null, new BigDecimal("4.50"), BigDecimal.ZERO, null, T0, null
        ));

        Thread.sleep(15);
        archivedAccount.archive();
        archivedAccount = tradingAccountRepository.saveAndFlush(archivedAccount);
        assertTrue(archivedAccount.isArchived());
        assertTrue(archivedAccount.getUpdatedAt().isAfter(initialAccountUpdatedAt));

        List<TradingAccount> allAccounts = tradingAccountRepository.findAllByUserIdOrderByCreatedAtAscIdAsc(user.getId());
        List<TradingAccount> nonArchivedAccounts =
                tradingAccountRepository.findAllByUserIdAndArchivedFalseOrderByCreatedAtAscIdAsc(user.getId());

        assertEquals(2, allAccounts.size());
        assertEquals(1, nonArchivedAccounts.size());
        assertEquals(activeAccount.getId(), nonArchivedAccounts.get(0).getId());
        assertTrue(tradingAccountRepository.findByIdAndUserId(archivedAccount.getId(), user.getId()).isPresent());
        assertTrue(tradingAccountRepository.findByIdAndUserIdAndArchivedFalse(archivedAccount.getId(), user.getId()).isEmpty());

        UUID archivedAccountId = archivedAccount.getId();
        assertThrows(DataIntegrityViolationException.class, () -> {
            tradingAccountRepository.deleteById(archivedAccountId);
            tradingAccountRepository.flush();
        });
        assertTrue(tradingAccountRepository.findByIdAndUserId(archivedAccountId, user.getId()).isPresent());
        assertTrue(tradeRepository.findByIdAndUserId(historicalTrade.getId(), user.getId()).isPresent());

        archivedAccount.unarchive();
        archivedAccount = tradingAccountRepository.saveAndFlush(archivedAccount);
        assertFalse(archivedAccount.isArchived());
        assertEquals(2, tradingAccountRepository.findAllByUserIdAndArchivedFalseOrderByCreatedAtAscIdAsc(user.getId()).size());

        Strategy activeStrategy = strategyRepository.saveAndFlush(new Strategy(user, "Active", null));
        Strategy legacyStrategy = strategyRepository.saveAndFlush(new Strategy(user, "Legacy", null));
        Instant initialStrategyUpdatedAt = legacyStrategy.getUpdatedAt();

        Thread.sleep(15);
        legacyStrategy.archive();
        legacyStrategy = strategyRepository.saveAndFlush(legacyStrategy);
        assertTrue(legacyStrategy.isArchived());
        assertTrue(legacyStrategy.getUpdatedAt().isAfter(initialStrategyUpdatedAt));

        assertEquals(2, strategyRepository.findAllByUserIdOrderByNameAsc(user.getId()).size());
        List<Strategy> nonArchivedStrategies = strategyRepository.findAllByUserIdAndArchivedFalseOrderByNameAsc(user.getId());
        assertEquals(1, nonArchivedStrategies.size());
        assertEquals(activeStrategy.getId(), nonArchivedStrategies.get(0).getId());

        legacyStrategy.unarchive();
        legacyStrategy = strategyRepository.saveAndFlush(legacyStrategy);
        assertFalse(legacyStrategy.isArchived());
        assertEquals(2, strategyRepository.findAllByUserIdAndArchivedFalseOrderByNameAsc(user.getId()).size());

        historicalTrade.assignStrategy(legacyStrategy);
        tradeRepository.saveAndFlush(historicalTrade);

        strategyRepository.deleteById(legacyStrategy.getId());
        strategyRepository.flush();

        assertEquals(1, tradeRepository.countByUserIdAndAccountId(user.getId(), archivedAccountId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT strategy_id FROM trades WHERE id = ?", UUID.class, historicalTrade.getId()
        ));
    }

    @Test
    void filtersTradesByStatusDateRangesAndOrdersDeterministicallyOnTies() {
        User user = createUser("queries@domain-test.local");
        TradingAccount account1 = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Account 1", "Broker", TradingAccountType.LIVE, "USD", new BigDecimal("10000")
        ));
        TradingAccount account2 = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Account 2", "Broker", TradingAccountType.PAPER, "USD", new BigDecimal("20000")
        ));

        Trade closedEarly = createClosedTrade(user, account1, 1L, "SPY", T0, T1, "110.00");
        Trade closedLate = createClosedTrade(user, account1, 2L, "QQQ", T1, T2, "120.00");
        Trade openNewest = tradeRepository.saveAndFlush(new Trade(
                user, account1, null, 3L, "TSLA", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("250"), new BigDecimal("10"), null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, T3, null
        ));
        Trade account2Closed = createClosedTrade(user, account2, 1L, "BTC-USD", T1, T3, "150.00");

        assertEquals(1, tradeRepository.findAllByUserIdAndStatusOrderByOpenedAtDescIdDesc(user.getId(), TradeStatus.OPEN).size());
        assertEquals(3, tradeRepository.findAllByUserIdAndStatusOrderByOpenedAtDescIdDesc(user.getId(), TradeStatus.CLOSED).size());
        assertEquals(2, tradeRepository.findAllByUserIdAndAccountIdAndStatusOrderByOpenedAtDescIdDesc(
                user.getId(), account1.getId(), TradeStatus.CLOSED
        ).size());
        assertEquals(2, tradeRepository.countByUserIdAndAccountIdAndStatus(
                user.getId(), account1.getId(), TradeStatus.CLOSED
        ));
        assertEquals(1, tradeRepository.countByUserIdAndAccountIdAndStatus(
                user.getId(), account1.getId(), TradeStatus.OPEN
        ));

        Page<Trade> recentUserTrades = tradeRepository.findAllByUserIdOrderByOpenedAtDescIdDesc(
                user.getId(), PageRequest.of(0, 2)
        );
        assertEquals(4, recentUserTrades.getTotalElements());
        assertEquals(2, recentUserTrades.getContent().size());
        assertEquals(openNewest.getId(), recentUserTrades.getContent().get(0).getId());

        Page<Trade> recentAccount1Trades = tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(
                user.getId(), account1.getId(), PageRequest.of(0, 2)
        );
        assertEquals(3, recentAccount1Trades.getTotalElements());
        assertEquals(List.of(openNewest.getId(), closedLate.getId()),
                recentAccount1Trades.getContent().stream().map(Trade::getId).toList());

        List<Trade> openedInRange = tradeRepository.findAllByUserAndAccountOpenedInRange(
                user.getId(), account1.getId(), T0, T3
        );
        assertEquals(List.of(closedLate.getId(), closedEarly.getId()),
                openedInRange.stream().map(Trade::getId).toList());

        List<Trade> allOpenedInRange = tradeRepository.findAllByUserOpenedInRange(user.getId(), T1, T3);
        assertEquals(2, allOpenedInRange.size());

        List<Trade> account1ClosedInRange = tradeRepository.findAllByUserAndAccountClosedInRange(
                user.getId(), account1.getId(), T1, T2
        );
        assertEquals(List.of(closedEarly.getId()),
                account1ClosedInRange.stream().map(Trade::getId).toList());

        List<Trade> allClosedInRange = tradeRepository.findAllByUserClosedInRange(
                user.getId(), T2, T3.plusSeconds(1)
        );
        assertEquals(List.of(account2Closed.getId(), closedLate.getId()),
                allClosedInRange.stream().map(Trade::getId).toList());

        Trade tie1 = tradeRepository.saveAndFlush(new Trade(
                user, account2, null, 2L, "AAA", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100"), BigDecimal.ONE, null, null, null, null, null, T2, null
        ));
        Trade tie2 = tradeRepository.saveAndFlush(new Trade(
                user, account2, null, 3L, "BBB", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100"), BigDecimal.ONE, null, null, null, null, null, T2, null
        ));
        Trade tie3 = tradeRepository.saveAndFlush(new Trade(
                user, account2, null, 4L, "CCC", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100"), BigDecimal.ONE, null, null, null, null, null, T2, null
        ));

        List<UUID> expectedTieOrder = List.of(tie1.getId(), tie2.getId(), tie3.getId()).stream()
                .sorted(Comparator.comparing(UUID::toString).reversed())
                .toList();

        Page<Trade> tiePage0 = tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(
                user.getId(), account2.getId(), PageRequest.of(0, 2)
        );
        Page<Trade> tiePage1 = tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(
                user.getId(), account2.getId(), PageRequest.of(1, 2)
        );

        assertEquals(4, tiePage0.getTotalElements());
        assertEquals(expectedTieOrder.subList(0, 2), tiePage0.getContent().stream().map(Trade::getId).toList());
        assertEquals(List.of(expectedTieOrder.get(2), account2Closed.getId()),
                tiePage1.getContent().stream().map(Trade::getId).toList());
    }

    @Test
    void fetchesRecentTradesWithAccountAndStrategyWithoutInitializingUser() {
        User user = createUser("dashboard@domain-test.local");
        User otherUser = createUser("other-dashboard@domain-test.local");

        TradingAccount account = tradingAccountRepository.saveAndFlush(new TradingAccount(
                user, "Main Swing", "Fidelity", TradingAccountType.LIVE, "USD", new BigDecimal("15000")
        ));
        Strategy strategy = strategyRepository.saveAndFlush(new Strategy(user, "Mean Reversion", "RSI bounce"));

        Trade withStrategy = tradeRepository.saveAndFlush(new Trade(
                user, account, strategy, 1L, "AMD", AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("140"), new BigDecimal("10"), null, null, null, null, null, T1, null
        ));
        Trade withoutStrategy = tradeRepository.saveAndFlush(new Trade(
                user, account, null, 2L, "INTC", AssetClass.STOCK, TradeSide.SELL,
                new BigDecimal("25"), new BigDecimal("50"), null, null, null, null, null, T0, null
        ));

        Page<Trade> page = tradeRepository.findRecentByUserIdAndAccountIdWithDetails(
                user.getId(), account.getId(), PageRequest.of(0, 10)
        );
        assertEquals(2, page.getTotalElements());
        // Ordered by tradeNumber DESC (withoutStrategy #2 before withStrategy #1) even though #1 has a later openedAt
        assertEquals(List.of(withoutStrategy.getId(), withStrategy.getId()),
                page.getContent().stream().map(Trade::getId).toList());

        Trade first = page.getContent().get(0);
        assertTrue(Hibernate.isInitialized(first.getAccount()));
        assertNull(first.getStrategy());
        assertFalse(Hibernate.isInitialized(first.getUser()));
        assertEquals("Main Swing", first.getAccount().getName());
        assertEquals("USD", first.getAccount().getCurrency());

        Trade second = page.getContent().get(1);
        assertTrue(Hibernate.isInitialized(second.getAccount()));
        assertTrue(Hibernate.isInitialized(second.getStrategy()));
        assertFalse(Hibernate.isInitialized(second.getUser()));
        assertEquals("Mean Reversion", second.getStrategy().getName());

        Page<Trade> otherUserPage = tradeRepository.findRecentByUserIdAndAccountIdWithDetails(
                otherUser.getId(), account.getId(), PageRequest.of(0, 10)
        );
        assertEquals(0, otherUserPage.getTotalElements());
        assertTrue(otherUserPage.getContent().isEmpty());
    }

    private User createUser(String email) {
        return userRepository.saveAndFlush(new User(
                "Domain",
                "Tester",
                email,
                "$2a$10$testhashvalue000000000000000000000000000000000000000",
                UserRole.USER,
                T0,
                "1.0"
        ));
    }

    private Trade createClosedTrade(
            User user,
            TradingAccount account,
            Long tradeNumber,
            String instrument,
            Instant openedAt,
            Instant closedAt,
            String exitPrice
    ) {
        Trade trade = new Trade(
                user, account, null, tradeNumber, instrument, AssetClass.STOCK, TradeSide.BUY,
                new BigDecimal("100.00"), new BigDecimal("10"), null, null, new BigDecimal("2.00"), BigDecimal.ZERO, null,
                openedAt, null
        );
        trade.close(new BigDecimal(exitPrice), closedAt);
        return tradeRepository.saveAndFlush(trade);
    }
}
