package com.selfedge.integration;

import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeDirection;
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

        Strategy strategy = strategyRepository.saveAndFlush(new Strategy(
                user,
                "  Opening Range Breakout  ",
                "Long or short breakout after the first 15 minutes with volume confirmation."
        ));

        Trade openTrade = new Trade(
                user,
                account,
                strategy,
                "  EUR/USD  ",
                AssetClass.FOREX,
                TradeDirection.LONG,
                new BigDecimal("1.08451234"),
                new BigDecimal("100000.00000000"),
                new BigDecimal("1.00000000"),
                "eur",
                new BigDecimal("1.08451234"),
                new BigDecimal("1.08200000"),
                new BigDecimal("1.09100000"),
                new BigDecimal("7.5000"),
                new BigDecimal("251.2345"),
                T0,
                "Clean breakout on London open."
        );
        Trade savedOpen = tradeRepository.saveAndFlush(openTrade);

        Trade closedTrade = new Trade(
                user,
                account,
                null,
                "AAPL",
                AssetClass.STOCK,
                TradeDirection.SHORT,
                new BigDecimal("195.25000000"),
                new BigDecimal("100.00000000"),
                new BigDecimal("1.00000000"),
                "USD",
                new BigDecimal("1.00000000"),
                new BigDecimal("197.00000000"),
                new BigDecimal("190.00000000"),
                new BigDecimal("2.5000"),
                new BigDecimal("175.0000"),
                T1,
                null
        );
        closedTrade.close(
                new BigDecimal("191.75000000"),
                T2,
                new BigDecimal("350.0000"),
                new BigDecimal("347.5000"),
                new BigDecimal("1.9857")
        );
        Trade savedClosed = tradeRepository.saveAndFlush(closedTrade);

        TradingAccount reloadedAccount = tradingAccountRepository.findByIdAndUserId(account.getId(), user.getId())
                .orElseThrow();
        assertEquals(account.getId(), reloadedAccount.getId());
        assertEquals("Interactive Brokers Margin", reloadedAccount.getName());
        assertEquals("Interactive Brokers", reloadedAccount.getBroker());
        assertEquals("USD", reloadedAccount.getCurrency());
        assertEquals(0, new BigDecimal("25000.1234").compareTo(reloadedAccount.getInitialBalance()));
        assertEquals(TradingAccountType.LIVE, reloadedAccount.getAccountType());
        assertFalse(reloadedAccount.isArchived());
        assertNotNull(reloadedAccount.getCreatedAt());
        assertNotNull(reloadedAccount.getUpdatedAt());

        Strategy reloadedStrategy = strategyRepository.findByIdAndUserId(strategy.getId(), user.getId())
                .orElseThrow();
        assertEquals("Opening Range Breakout", reloadedStrategy.getName());
        assertEquals(strategy.getDescription(), reloadedStrategy.getDescription());
        assertFalse(reloadedStrategy.isArchived());
        assertNotNull(reloadedStrategy.getCreatedAt());
        assertNotNull(reloadedStrategy.getUpdatedAt());

        Trade reloadedOpen = tradeRepository.findByIdAndUserId(savedOpen.getId(), user.getId()).orElseThrow();
        assertEquals("EUR/USD", reloadedOpen.getSymbol());
        assertEquals(AssetClass.FOREX, reloadedOpen.getAssetClass());
        assertEquals(TradeDirection.LONG, reloadedOpen.getDirection());
        assertEquals(TradeStatus.OPEN, reloadedOpen.getStatus());
        assertEquals("EUR", reloadedOpen.getQuoteCurrency());
        assertEquals(0, new BigDecimal("1.08451234").compareTo(reloadedOpen.getEntryPrice()));
        assertEquals(0, new BigDecimal("100000.00000000").compareTo(reloadedOpen.getQuantity()));
        assertEquals(0, new BigDecimal("1.00000000").compareTo(reloadedOpen.getContractMultiplier()));
        assertEquals(0, new BigDecimal("1.08451234").compareTo(reloadedOpen.getPnlConversionRate()));
        assertEquals(0, new BigDecimal("1.08200000").compareTo(reloadedOpen.getStopLoss()));
        assertEquals(0, new BigDecimal("1.09100000").compareTo(reloadedOpen.getTakeProfit()));
        assertEquals(0, new BigDecimal("7.5000").compareTo(reloadedOpen.getFees()));
        assertEquals(0, new BigDecimal("251.2345").compareTo(reloadedOpen.getInitialRiskAmount()));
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
        assertEquals(TradeStatus.CLOSED, reloadedClosed.getStatus());
        assertNull(reloadedClosed.getStrategy());
        assertEquals(0, new BigDecimal("191.75000000").compareTo(reloadedClosed.getExitPrice()));
        assertEquals(0, new BigDecimal("350.0000").compareTo(reloadedClosed.getGrossPnl()));
        assertEquals(0, new BigDecimal("347.5000").compareTo(reloadedClosed.getNetPnl()));
        assertEquals(0, new BigDecimal("1.9857").compareTo(reloadedClosed.getRMultiple()));
        assertEquals(T1, reloadedClosed.getOpenedAt());
        assertEquals(T2, reloadedClosed.getClosedAt());

        UUID jdbcTradeId = jdbcTemplate.queryForObject(
                "SELECT id FROM trades WHERE id = ?", UUID.class, savedOpen.getId()
        );
        assertEquals(savedOpen.getId(), jdbcTradeId);
    }

    @Test
    void persistsFeesAndInitialBalanceZeroDefaultsWithScaleFour() {
        User user = createUser("defaults@domain-test.local");
        TradingAccount account = new TradingAccount(
                user, "Zero Defaults", null, TradingAccountType.PAPER, null, null
        );
        assertEquals(new BigDecimal("0.0000"), account.getInitialBalance());
        assertEquals("USD", account.getCurrency());
        account = tradingAccountRepository.saveAndFlush(account);

        Trade trade = new Trade(
                user, account, null, "SPY", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("500"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T0, null
        );
        assertEquals(new BigDecimal("0.0000"), trade.getFees());
        trade = tradeRepository.saveAndFlush(trade);

        BigDecimal dbBalance = jdbcTemplate.queryForObject(
                "SELECT initial_balance FROM trading_accounts WHERE id = ?", BigDecimal.class, account.getId()
        );
        BigDecimal dbFees = jdbcTemplate.queryForObject(
                "SELECT fees FROM trades WHERE id = ?", BigDecimal.class, trade.getId()
        );
        assertNotNull(dbBalance);
        assertNotNull(dbFees);
        assertEquals(0, new BigDecimal("0.0000").compareTo(dbBalance));
        assertEquals(0, new BigDecimal("0.0000").compareTo(dbFees));
        assertEquals(4, dbBalance.scale());
        assertEquals(4, dbFees.scale());
    }

    @Test
    void persistsAllEnumsAsStrings() {
        User user = createUser("enums@domain-test.local");

        TradingAccount lastAccount = null;
        for (TradingAccountType type : TradingAccountType.values()) {
            lastAccount = tradingAccountRepository.saveAndFlush(new TradingAccount(
                    user,
                    "Account " + type.name(),
                    "Broker",
                    type,
                    "USD",
                    BigDecimal.ZERO
            ));
            String dbType = jdbcTemplate.queryForObject(
                    "SELECT account_type FROM trading_accounts WHERE id = ?", String.class, lastAccount.getId()
            );
            assertEquals(type.name(), dbType);
        }

        for (AssetClass assetClass : AssetClass.values()) {
            Trade trade = tradeRepository.saveAndFlush(new Trade(
                    user, lastAccount, null, "SYM", assetClass, TradeDirection.LONG,
                    new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                    null, null, null, null, T0, null
            ));
            String dbAssetClass = jdbcTemplate.queryForObject(
                    "SELECT asset_class FROM trades WHERE id = ?", String.class, trade.getId()
            );
            assertEquals(assetClass.name(), dbAssetClass);
        }

        for (TradeDirection direction : TradeDirection.values()) {
            Trade trade = tradeRepository.saveAndFlush(new Trade(
                    user, lastAccount, null, "DIR", AssetClass.STOCK, direction,
                    new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                    null, null, null, null, T0, null
            ));
            String dbDirection = jdbcTemplate.queryForObject(
                    "SELECT direction FROM trades WHERE id = ?", String.class, trade.getId()
            );
            assertEquals(direction.name(), dbDirection);
        }

        Trade closedTrade = new Trade(
                user, lastAccount, null, "CLS", AssetClass.STOCK, TradeDirection.SHORT,
                new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, BigDecimal.ZERO, null, T0, null
        );
        closedTrade.close(new BigDecimal("95"), T1, new BigDecimal("5"), new BigDecimal("5"), null);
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
                new Trade(user, account, null, "  ", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, new BigDecimal("-1"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ZERO, "USD", BigDecimal.ONE,
                        null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ZERO,
                        null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, new BigDecimal("-0.01"), null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, null, new BigDecimal("-5"), T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, "US", BigDecimal.ONE,
                        null, null, null, null, T0, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(user, account, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, null, null, null, null));

        Trade trade = new Trade(
                user, account, null, "MSFT", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("400"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T1, null
        );

        // Invalid close arguments fail immediately
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(null, T2, BigDecimal.TEN, BigDecimal.TEN, null));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(BigDecimal.ZERO, T2, BigDecimal.TEN, BigDecimal.TEN, null));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("-10"), T2, BigDecimal.TEN, BigDecimal.TEN, null));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("410"), null, BigDecimal.TEN, BigDecimal.TEN, null));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("410"), T0, BigDecimal.TEN, BigDecimal.TEN, null));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("410"), T2, null, BigDecimal.TEN, null));
        assertThrows(IllegalArgumentException.class, () ->
                trade.close(new BigDecimal("410"), T2, BigDecimal.TEN, null, null));

        assertEquals(TradeStatus.OPEN, trade.getStatus());

        // Valid close succeeds and blocks re-closing
        trade.close(new BigDecimal("410"), T2, BigDecimal.TEN, BigDecimal.TEN, null);
        Trade saved = tradeRepository.saveAndFlush(trade);
        assertEquals(TradeStatus.CLOSED, saved.getStatus());

        assertThrows(IllegalStateException.class, () ->
                saved.close(new BigDecimal("420"), T3, new BigDecimal("20"), new BigDecimal("20"), null));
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
                userA, accountA, strategyA, "NVDA", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("120"), new BigDecimal("10"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, BigDecimal.ZERO, null, T0, null
        ));
        tradeRepository.saveAndFlush(new Trade(
                userB, accountB, strategyB, "MSFT", AssetClass.STOCK, TradeDirection.SHORT,
                new BigDecimal("410"), new BigDecimal("5"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, BigDecimal.ZERO, null, T1, null
        ));

        // Cross-user repository queries return empty / zero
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

        // Positive-path owner-scoped repository queries and strategy queries
        assertEquals(1, tradingAccountRepository.findAllByUserIdOrderByCreatedAtAscIdAsc(userA.getId()).size());
        assertEquals(1, strategyRepository.findAllByUserIdOrderByNameAsc(userA.getId()).size());
        assertEquals(1, tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(userA.getId(), accountA.getId()).size());
        assertEquals(1, tradeRepository.countByUserIdAndAccountId(userA.getId(), accountA.getId()));
        List<Trade> userAStrategyTrades = tradeRepository.findAllByUserIdAndStrategyIdOrderByOpenedAtDescIdDesc(
                userA.getId(), strategyA.getId()
        );
        assertEquals(List.of(tradeA.getId()), userAStrategyTrades.stream().map(Trade::getId).toList());
        assertEquals(1, tradeRepository.countByUserIdAndStrategyId(userA.getId(), strategyA.getId()));

        // Domain-level guard rejects linking User B's trade to User A's account
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(
                        userB, accountA, null, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        new BigDecimal("190"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, BigDecimal.ZERO, null, T2, null
                ));

        // Domain-level guard rejects assigning User A's strategy to User B's trade (constructor & mutator)
        assertThrows(IllegalArgumentException.class, () ->
                new Trade(
                        userB, accountB, strategyA, "AAPL", AssetClass.STOCK, TradeDirection.LONG,
                        new BigDecimal("190"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                        null, null, BigDecimal.ZERO, null, T2, null
                ));
        assertThrows(IllegalArgumentException.class, () -> tradeA.assignStrategy(strategyB));

        // Valid strategy clearing via null remains supported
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
                user, archivedAccount, null, "ES", AssetClass.FUTURES, TradeDirection.LONG,
                new BigDecimal("5800"), BigDecimal.ONE, new BigDecimal("50"), "USD", BigDecimal.ONE,
                null, null, new BigDecimal("4.50"), null, T0, null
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

        // Historical trades remain intact after archiving account
        assertEquals(1, tradeRepository.findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(
                user.getId(), archivedAccount.getId()
        ).size());

        // Deleting an account with historical trades is rejected by ON DELETE RESTRICT and preserves both rows
        UUID archivedAccountId = archivedAccount.getId();
        assertThrows(DataIntegrityViolationException.class, () -> {
            tradingAccountRepository.deleteById(archivedAccountId);
            tradingAccountRepository.flush();
        });
        assertTrue(tradingAccountRepository.findByIdAndUserId(archivedAccountId, user.getId()).isPresent());
        assertTrue(tradeRepository.findByIdAndUserId(historicalTrade.getId(), user.getId()).isPresent());

        // Unarchive account restores it to non-archived query
        archivedAccount.unarchive();
        archivedAccount = tradingAccountRepository.saveAndFlush(archivedAccount);
        assertFalse(archivedAccount.isArchived());
        assertEquals(2, tradingAccountRepository.findAllByUserIdAndArchivedFalseOrderByCreatedAtAscIdAsc(user.getId()).size());

        // Strategy archive, unarchive, updatedAt advancement, and non-cascading deletion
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

        Trade closedEarly = createClosedTrade(user, account1, "SPY", T0, T1, "100.00", "98.00");
        Trade closedLate = createClosedTrade(user, account1, "QQQ", T1, T2, "200.00", "196.00");
        Trade openNewest = tradeRepository.saveAndFlush(new Trade(
                user, account1, null, "TSLA", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("250"), new BigDecimal("10"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, BigDecimal.ZERO, null, T3, null
        ));
        Trade account2Closed = createClosedTrade(user, account2, "BTC-USD", T1, T3, "500.00", "490.00");

        // Status filtering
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

        // Recent trades ordered by openedAt DESC, id DESC with pagination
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

        // Half-open [from, to) openedAt range filtering
        List<Trade> openedInRange = tradeRepository.findAllByUserAndAccountOpenedInRange(
                user.getId(), account1.getId(), T0, T3
        );
        assertEquals(List.of(closedLate.getId(), closedEarly.getId()),
                openedInRange.stream().map(Trade::getId).toList());

        List<Trade> allOpenedInRange = tradeRepository.findAllByUserOpenedInRange(user.getId(), T1, T3);
        assertEquals(2, allOpenedInRange.size());

        // Half-open [from, to) closedAt range filtering (implicitly CLOSED only)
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

        // Equal-timestamp deterministic pagination ordered by openedAt DESC, id DESC
        Trade tie1 = tradeRepository.saveAndFlush(new Trade(
                user, account2, null, "AAA", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T2, null
        ));
        Trade tie2 = tradeRepository.saveAndFlush(new Trade(
                user, account2, null, "BBB", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T2, null
        ));
        Trade tie3 = tradeRepository.saveAndFlush(new Trade(
                user, account2, null, "CCC", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T2, null
        ));

        // Compare lowercase RFC 4122 UUID strings to match SQL unsigned UUID ordering (Java's UUID.compareTo is signed).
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
                user, account, strategy, "AMD", AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("140"), new BigDecimal("10"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T1, null
        ));
        Trade withoutStrategy = tradeRepository.saveAndFlush(new Trade(
                user, account, null, "INTC", AssetClass.STOCK, TradeDirection.SHORT,
                new BigDecimal("25"), new BigDecimal("50"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, null, null, T0, null
        ));

        // Access outside any transaction (open-in-view: false) verifies @EntityGraph eagerly loaded account & strategy
        Page<Trade> page = tradeRepository.findRecentByUserIdAndAccountIdWithDetails(
                user.getId(), account.getId(), PageRequest.of(0, 10)
        );
        assertEquals(2, page.getTotalElements());
        assertEquals(List.of(withStrategy.getId(), withoutStrategy.getId()),
                page.getContent().stream().map(Trade::getId).toList());

        Trade first = page.getContent().get(0);
        assertTrue(Hibernate.isInitialized(first.getAccount()));
        assertTrue(Hibernate.isInitialized(first.getStrategy()));
        assertFalse(Hibernate.isInitialized(first.getUser()));
        assertEquals("Main Swing", first.getAccount().getName());
        assertEquals("USD", first.getAccount().getCurrency());
        assertEquals("Mean Reversion", first.getStrategy().getName());

        Trade second = page.getContent().get(1);
        assertTrue(Hibernate.isInitialized(second.getAccount()));
        assertNull(second.getStrategy());
        assertFalse(Hibernate.isInitialized(second.getUser()));

        // Cross-user call returns empty page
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
            String symbol,
            Instant openedAt,
            Instant closedAt,
            String grossPnl,
            String netPnl
    ) {
        Trade trade = new Trade(
                user, account, null, symbol, AssetClass.STOCK, TradeDirection.LONG,
                new BigDecimal("100.00"), new BigDecimal("10"), BigDecimal.ONE, "USD", BigDecimal.ONE,
                null, null, new BigDecimal("2.00"), null, openedAt, null
        );
        trade.close(
                new BigDecimal("110.00"),
                closedAt,
                new BigDecimal(grossPnl),
                new BigDecimal(netPnl),
                null
        );
        return tradeRepository.saveAndFlush(trade);
    }
}
