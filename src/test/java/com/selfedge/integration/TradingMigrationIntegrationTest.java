package com.selfedge.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class TradingMigrationIntegrationTest {

    private static final Instant OPENED_AT = Instant.parse("2026-12-01T14:30:00Z");
    private static final Instant CLOSED_AT = Instant.parse("2026-12-01T16:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-01T16:05:00Z");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM strategies");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@migration-test.local'");
    }

    @Test
    void flywayAppliesV1ThroughV4Successfully() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, description, success FROM flyway_schema_history WHERE version IN ('1', '2', '3', '4') ORDER BY installed_rank"
        );

        assertEquals(4, history.size());
        assertEquals("1", history.get(0).get("version"));
        assertEquals(Boolean.TRUE, history.get(0).get("success"));
        assertEquals("2", history.get(1).get("version"));
        assertEquals("create trading tables", history.get(1).get("description"));
        assertEquals(Boolean.TRUE, history.get(1).get("success"));
        assertEquals("3", history.get(2).get("version"));
        assertEquals(Boolean.TRUE, history.get(2).get("success"));
        assertEquals("4", history.get(3).get("version"));
        assertEquals("relax trade optional fields", history.get(3).get("description"));
        assertEquals(Boolean.TRUE, history.get(3).get("success"));
    }

    @Test
    void createsExpectedTablesColumnsIndexesAndNumericPrecision() throws Exception {
        Set<String> tables = new HashSet<>();
        Set<String> tradeColumns = new HashSet<>();
        Map<String, Set<String>> indexesByTable = new HashMap<>();

        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();

            try (ResultSet rs = meta.getTables(null, "public", null, new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME"));
                }
            }

            assertTrue(tables.contains("trading_accounts"));
            assertTrue(tables.contains("strategies"));
            assertTrue(tables.contains("trades"));
            assertFalse(tables.contains("journal_entries"));

            try (ResultSet rs = meta.getColumns(null, "public", "trades", null)) {
                while (rs.next()) {
                    tradeColumns.add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }

            // Confirm revised and added columns exist
            assertTrue(tradeColumns.contains("trade_number"));
            assertTrue(tradeColumns.contains("instrument"));
            assertTrue(tradeColumns.contains("side"));
            assertTrue(tradeColumns.contains("swap_fee"));
            assertTrue(tradeColumns.contains("planned_risk"));
            assertTrue(tradeColumns.contains("stop_loss"));
            assertTrue(tradeColumns.contains("take_profit"));

            // Confirm removed and renamed columns no longer exist
            assertFalse(tradeColumns.contains("symbol"));
            assertFalse(tradeColumns.contains("direction"));
            assertFalse(tradeColumns.contains("contract_multiplier"));
            assertFalse(tradeColumns.contains("quote_currency"));
            assertFalse(tradeColumns.contains("pnl_conversion_rate"));
            assertFalse(tradeColumns.contains("initial_risk_amount"));

            for (String table : List.of("trading_accounts", "strategies", "trades")) {
                Set<String> indexes = new HashSet<>();
                try (ResultSet rs = meta.getIndexInfo(null, "public", table, false, false)) {
                    while (rs.next()) {
                        String indexName = rs.getString("INDEX_NAME");
                        if (indexName != null) {
                            indexes.add(indexName.toLowerCase());
                        }
                    }
                }
                indexesByTable.put(table, indexes);
            }

            assertColumnPrecision(meta, "trading_accounts", "initial_balance", 19, 4);
            assertColumnPrecision(meta, "trades", "entry_price", 19, 8);
            assertColumnPrecision(meta, "trades", "exit_price", 19, 8);
            assertColumnPrecision(meta, "trades", "quantity", 19, 8);
            assertColumnPrecision(meta, "trades", "stop_loss", 19, 8);
            assertColumnPrecision(meta, "trades", "take_profit", 19, 8);
            assertColumnPrecision(meta, "trades", "fees", 19, 4);
            assertColumnPrecision(meta, "trades", "swap_fee", 19, 4);
            assertColumnPrecision(meta, "trades", "gross_pnl", 19, 4);
            assertColumnPrecision(meta, "trades", "net_pnl", 19, 4);
            assertColumnPrecision(meta, "trades", "planned_risk", 19, 4);
            assertColumnPrecision(meta, "trades", "r_multiple", 10, 4);
        }

        assertTrue(indexesByTable.get("trading_accounts").contains("idx_trading_accounts_user_archived"));
        assertTrue(indexesByTable.get("trades").contains("idx_trades_user_status_closed_at"));
        assertTrue(indexesByTable.get("trades").contains("idx_trades_user_account_closed_at"));
        assertTrue(indexesByTable.get("trades").contains("idx_trades_user_opened_at"));
        assertTrue(indexesByTable.get("trades").contains("idx_trades_strategy_id"));
    }

    @Test
    void appliesExpectedColumnDefaults() {
        UUID userId = insertUser("defaults@migration-test.local");
        UUID accountId = UUID.randomUUID();
        UUID strategyId = UUID.randomUUID();
        UUID tradeId = UUID.randomUUID();

        jdbcTemplate.update(
                """
                INSERT INTO trading_accounts (id, user_id, name, account_type, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                accountId, userId, "Default Account", "LIVE", ts(NOW), ts(NOW)
        );

        jdbcTemplate.update(
                """
                INSERT INTO strategies (id, user_id, name, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                strategyId, userId, "Breakout", ts(NOW), ts(NOW)
        );

        jdbcTemplate.update(
                """
                INSERT INTO trades (
                    id, user_id, account_id, strategy_id, trade_number, instrument, asset_class, side, status,
                    entry_price, quantity, opened_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tradeId, userId, accountId, strategyId, 1L, "AAPL", "STOCK", "BUY", "OPEN",
                new BigDecimal("190.50000000"), new BigDecimal("10.00000000"),
                ts(OPENED_AT), ts(NOW), ts(NOW)
        );

        Map<String, Object> account = jdbcTemplate.queryForMap(
                "SELECT currency, initial_balance, next_trade_number, archived FROM trading_accounts WHERE id = ?", accountId
        );
        assertEquals("USD", account.get("currency"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) account.get("initial_balance")));
        assertEquals(1L, ((Number) account.get("next_trade_number")).longValue());
        assertEquals(Boolean.FALSE, account.get("archived"));

        Boolean strategyArchived = jdbcTemplate.queryForObject(
                "SELECT archived FROM strategies WHERE id = ?", Boolean.class, strategyId
        );
        assertEquals(Boolean.FALSE, strategyArchived);

        Map<String, Object> trade = jdbcTemplate.queryForMap(
                "SELECT fees, swap_fee FROM trades WHERE id = ?", tradeId
        );
        // V4 removes DEFAULT 0 and NOT NULL from fees and swap_fee so omitted values persist as NULL.
        assertNull(trade.get("fees"));
        assertNull(trade.get("swap_fee"));
    }

    @Test
    void supportsNullableEntryPriceOpenedAtFeesAndSwapFeeWhilePreservingExplicitZeroAndConstraints() {
        UUID userId = insertUser("v4-nulls@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"), 1L);

        // OPEN trade with NULL entry_price, opened_at, fees, swap_fee (only required columns populated)
        UUID allOptionalNullOpen = insertTradeRaw(
                userId, accountId, null, 1L, "OPEN",
                null, null, "10", null, null, null, null, null, null, null, null
        );
        Map<String, Object> openRow = jdbcTemplate.queryForMap(
                "SELECT entry_price, opened_at, fees, swap_fee, exit_price, closed_at, gross_pnl, net_pnl, r_multiple FROM trades WHERE id = ?",
                allOptionalNullOpen
        );
        assertNull(openRow.get("entry_price"));
        assertNull(openRow.get("opened_at"));
        assertNull(openRow.get("fees"));
        assertNull(openRow.get("swap_fee"));
        assertNull(openRow.get("exit_price"));
        assertNull(openRow.get("closed_at"));
        assertNull(openRow.get("gross_pnl"));
        assertNull(openRow.get("net_pnl"));
        assertNull(openRow.get("r_multiple"));

        // Explicit zero fees and swap_fee persist as 0 (distinct from NULL)
        UUID explicitZeroId = insertTradeRaw(
                userId, accountId, null, 2L, "OPEN",
                null, null, "5", "0", "0", null, null, null, null, null, null
        );
        Map<String, Object> zeroRow = jdbcTemplate.queryForMap(
                "SELECT fees, swap_fee FROM trades WHERE id = ?", explicitZeroId
        );
        assertNotNull(zeroRow.get("fees"));
        assertNotNull(zeroRow.get("swap_fee"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) zeroRow.get("fees")));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) zeroRow.get("swap_fee")));

        // Negative swap_fee remains valid; negative fees rejected
        UUID negativeSwapId = insertTradeRaw(
                userId, accountId, null, 3L, "OPEN",
                null, null, "5", "1.25", "-2.50", null, null, null, null, null, null
        );
        assertEquals(0, new BigDecimal("-2.5000").compareTo(
                jdbcTemplate.queryForObject("SELECT swap_fee FROM trades WHERE id = ?", BigDecimal.class, negativeSwapId)
        ));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 4L, "OPEN",
                        null, null, "5", "-0.01", null, null, null, null, null, null, null));

        // Zero and negative entry_price rejected even though NULL is allowed
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 5L, "OPEN",
                        "0", null, "5", null, null, null, null, null, null, null, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 6L, "OPEN",
                        "-10.00", null, "5", null, null, null, null, null, null, null, null));

        // account_id NOT NULL and quantity NOT NULL remain enforced
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, null, null, 7L, "OPEN",
                        null, null, "5", null, null, null, null, null, null, null, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 8L, "OPEN",
                        null, null, null, null, null, null, null, null, null, null, null));
    }

    @Test
    void rejectsInvalidTradingAccountValuesIncludingNextTradeNumber() {
        UUID userId = insertUser("accounts@migration-test.local");

        for (String validType : List.of("LIVE", "PAPER", "FUNDED", "BACKTEST")) {
            insertAccount(userId, "Account " + validType, validType, "USD", BigDecimal.ZERO, 1L);
        }

        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Bad Type", "DEMO", "USD", BigDecimal.ZERO, 1L));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Lower Currency", "LIVE", "usd", BigDecimal.ZERO, 1L));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Short Currency", "LIVE", "US", BigDecimal.ZERO, 1L));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Negative Balance", "LIVE", "USD", new BigDecimal("-0.01"), 1L));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Zero Next Number", "LIVE", "USD", BigDecimal.ZERO, 0L));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Negative Next Number", "LIVE", "USD", BigDecimal.ZERO, -5L));
    }

    @Test
    void enforcesTradeNumberPositivityNotNullAndAccountWiseUniqueness() {
        UUID userId = insertUser("trade-num@migration-test.local");
        UUID account1 = insertAccount(userId, "Account 1", "LIVE", "USD", new BigDecimal("10000.0000"), 1L);
        UUID account2 = insertAccount(userId, "Account 2", "PAPER", "USD", new BigDecimal("10000.0000"), 1L);

        // Same trade_number is allowed on different accounts
        insertOpenTrade(userId, account1, null, 1L, "AAPL", "STOCK", "BUY", "100", "1", "0", "0", null);
        insertOpenTrade(userId, account2, null, 1L, "MSFT", "STOCK", "SELL", "200", "2", "0", "0", null);

        // Duplicate trade_number on the same account is rejected
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, account1, null, 1L, "NVDA", "STOCK", "BUY", "150", "1", "0", "0", null));

        // Zero, negative, and NULL trade_number are rejected
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, account1, null, 0L, "NVDA", "STOCK", "BUY", "150", "1", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, account1, null, -1L, "NVDA", "STOCK", "BUY", "150", "1", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, account1, null, null, "NVDA", "STOCK", "BUY", "150", "1", "0", "0", null));
    }

    @Test
    void enforcesStrategyNameUniquenessPerUser() {
        UUID user1 = insertUser("strat1@migration-test.local");
        UUID user2 = insertUser("strat2@migration-test.local");

        insertStrategy(user1, "Opening Range Breakout");
        insertStrategy(user2, "Opening Range Breakout");

        assertThrows(DataIntegrityViolationException.class, () ->
                insertStrategy(user1, "Opening Range Breakout"));
    }

    @Test
    void rejectsInvalidTradeEnumsAndNumericConstraintsAndAllowsSignedSwapFee() {
        UUID userId = insertUser("trades-checks@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"), 1L);

        long seq = 1L;
        for (String assetClass : List.of("STOCK", "OPTIONS", "FOREX", "CRYPTO", "FUTURES", "COMMODITY", "INDEX", "OTHER")) {
            insertOpenTrade(userId, accountId, null, seq++, "SYM", assetClass, "BUY", "100", "1", "0", "0", null);
        }
        // Positive and negative swap fees accepted
        insertOpenTrade(userId, accountId, null, seq++, "XAUUSD", "COMMODITY", "SELL", "2650", "1", "0", "3.25", "0");
        insertOpenTrade(userId, accountId, null, seq++, "EURUSD", "FOREX", "SELL", "1.0850", "1000", "0", "-1.75", "10");

        // Invalid asset class, obsolete LONG/SHORT sides, invalid side, invalid status
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 100L, "SYM", "BOND", "BUY", "100", "1", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 101L, "SYM", "STOCK", "LONG", "100", "1", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 102L, "SYM", "STOCK", "SHORT", "100", "1", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 103L, "SYM", "STOCK", "FLAT", "100", "1", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 104L, "PENDING",
                        "100", null, "1", "0", "0", null, null, null, null, OPENED_AT, null));

        // Zero and negative quantity
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 105L, "SYM", "STOCK", "BUY", "100", "0", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 106L, "SYM", "STOCK", "BUY", "100", "-5", "0", "0", null));

        // Negative fees and negative planned risk
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 107L, "SYM", "STOCK", "BUY", "100", "1", "-0.01", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, 108L, "SYM", "STOCK", "BUY", "100", "1", "0", "0", "-10.00"));
    }

    @Test
    void enforcesPositivePriceConstraintsWhenProvided() {
        UUID userId = insertUser("prices@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"), 1L);

        UUID openNullLevels = insertTradeWithPrices(userId, accountId, 1L, "OPEN",
                "100.00", null, null, null, null, null, OPENED_AT, null);
        assertNotNull(openNullLevels);

        UUID closedPositiveLevels = insertTradeWithPrices(userId, accountId, 2L, "CLOSED",
                "100.00", "110.00", "95.00", "120.00", "10.00", "10.00", OPENED_AT, CLOSED_AT);
        assertNotNull(closedPositiveLevels);

        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 3L, "OPEN",
                        "0", null, null, null, null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 4L, "OPEN",
                        "-10.50", null, null, null, null, null, OPENED_AT, null));

        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 5L, "CLOSED",
                        "100.00", "0", null, null, "-100.00", "-100.00", OPENED_AT, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 6L, "CLOSED",
                        "100.00", "-5.00", null, null, "-105.00", "-105.00", OPENED_AT, CLOSED_AT));

        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 7L, "OPEN",
                        "100.00", null, "0", null, null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 8L, "OPEN",
                        "100.00", null, "-95.00", null, null, null, OPENED_AT, null));

        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 9L, "OPEN",
                        "100.00", null, null, "0", null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, 10L, "OPEN",
                        "100.00", null, null, "-120.00", null, null, OPENED_AT, null));
    }

    @Test
    void preventsCrossUserTradingAccountReference() {
        UUID userA = insertUser("owner-a@migration-test.local");
        UUID userB = insertUser("owner-b@migration-test.local");
        UUID accountOwnedByA = insertAccount(userA, "User A Account", "LIVE", "USD", new BigDecimal("5000.0000"), 1L);

        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userB, accountOwnedByA, null, 1L, "AAPL", "STOCK", "BUY", "150", "10", "0", "0", null));
    }

    @Test
    void preventsDeletingTradingAccountWithAssociatedTrades() {
        UUID userId = insertUser("account-restrict@migration-test.local");
        UUID accountWithTrades = insertAccount(userId, "Active Account", "LIVE", "USD", new BigDecimal("10000.0000"), 1L);
        UUID emptyAccount = insertAccount(userId, "Empty Account", "PAPER", "USD", BigDecimal.ZERO, 1L);
        UUID tradeId = insertOpenTrade(userId, accountWithTrades, null, 1L, "AAPL", "STOCK", "BUY",
                "190", "10", "0", "0", "100.00");

        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update("DELETE FROM trading_accounts WHERE id = ?", accountWithTrades));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trading_accounts WHERE id = ?", Integer.class, accountWithTrades));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trades WHERE id = ?", Integer.class, tradeId));

        int deletedEmpty = jdbcTemplate.update("DELETE FROM trading_accounts WHERE id = ?", emptyAccount);
        assertEquals(1, deletedEmpty);
    }

    @Test
    void deletingStrategySetsTradeStrategyIdToNullWithoutAffectingTradeOwner() {
        UUID userId = insertUser("strat-delete@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "PAPER", "USD", new BigDecimal("25000.0000"), 1L);
        UUID strategyId = insertStrategy(userId, "VWAP Reclaim");
        UUID tradeId = insertOpenTrade(userId, accountId, strategyId, 1L, "MSFT", "STOCK", "BUY",
                "420", "5", "1.50", "0", "250.00");

        jdbcTemplate.update("DELETE FROM strategies WHERE id = ?", strategyId);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT user_id, strategy_id FROM trades WHERE id = ?", tradeId
        );
        assertEquals(userId, row.get("user_id"));
        assertNull(row.get("strategy_id"));
    }

    @Test
    void enforcesOpenAndClosedTradeLifecycleConstraintsIncludingNullRMultipleWhenOpen() {
        UUID userId = insertUser("lifecycle@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"), 1L);

        // Valid OPEN trade
        insertTradeRaw(userId, accountId, null, 1L, "OPEN",
                "100", null, "10", "2.00", "0", null, null, "200.00", null, OPENED_AT, null);

        // OPEN trade with each forbidden closing column set (including r_multiple)
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 2L, "OPEN",
                        "100", "110", "10", "2.00", "0", null, null, "200.00", null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 3L, "OPEN",
                        "100", null, "10", "2.00", "0", null, null, "200.00", null, OPENED_AT, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 4L, "OPEN",
                        "100", null, "10", "2.00", "0", "100.00", null, "200.00", null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 5L, "OPEN",
                        "100", null, "10", "2.00", "0", null, "98.00", "200.00", null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 6L, "OPEN",
                        "100", null, "10", "2.00", "0", null, null, "200.00", "0.5000", OPENED_AT, null));

        // Valid CLOSED trade: (110 - 100) * 10 = 100 gross, 100 - 2 - 3 = 95 net, 95 / 200 = 0.4750 R
        UUID closedId = insertTradeRaw(userId, accountId, null, 7L, "CLOSED",
                "100", "110", "10", "2.00", "3.00", "100.00", "95.00", "200.00", "0.4750",
                OPENED_AT, CLOSED_AT);
        assertNotNull(closedId);

        // V4: CLOSED trade with all five closing fields NULL is valid
        UUID closedAllNull = insertTradeRaw(userId, accountId, null, 8L, "CLOSED",
                null, null, "10", null, null, null, null, null, null,
                null, null);
        assertNotNull(closedAllNull);

        // V4: CLOSED trade accepts each of the five closing fields independently
        assertNotNull(insertTradeRaw(userId, accountId, null, 9L, "CLOSED",
                null, "110.00", "10", null, null, null, null, null, null,
                null, null));
        assertNotNull(insertTradeRaw(userId, accountId, null, 10L, "CLOSED",
                null, null, "10", null, null, null, null, null, null,
                null, CLOSED_AT));
        assertNotNull(insertTradeRaw(userId, accountId, null, 11L, "CLOSED",
                null, null, "10", null, null, "100.00", null, null, null,
                null, null));
        assertNotNull(insertTradeRaw(userId, accountId, null, 12L, "CLOSED",
                null, null, "10", null, null, null, "98.00", null, null,
                null, null));
        assertNotNull(insertTradeRaw(userId, accountId, null, 13L, "CLOSED",
                null, null, "10", null, null, null, null, null, "1.5000",
                null, null));

        // V4: Either timestamp NULL is accepted; closed_at earlier than opened_at rejected when both present
        assertNotNull(insertTradeRaw(userId, accountId, null, 14L, "CLOSED",
                "100", "110", "10", null, null, null, null, null, null,
                OPENED_AT, null));
        assertNotNull(insertTradeRaw(userId, accountId, null, 15L, "CLOSED",
                "100", "110", "10", null, null, null, null, null, null,
                null, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, 16L, "CLOSED",
                        "100", "110", "10", "2.00", "0", "100.00", "98.00", "200.00", null,
                        CLOSED_AT, OPENED_AT));
    }

    @Test
    void deletingUserRequiresRemovingTradesFirstThenCascadesToAccountsAndStrategies() {
        UUID userId = insertUser("cascade@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("5000.0000"), 1L);
        UUID strategyId = insertStrategy(userId, "Momentum");
        insertOpenTrade(userId, accountId, strategyId, 1L, "NVDA", "STOCK", "BUY",
                "120", "10", "1.00", "0", "100.00");

        assertEquals(1, countByUser("trading_accounts", userId));
        assertEquals(1, countByUser("strategies", userId));
        assertEquals(1, countByUser("trades", userId));

        jdbcTemplate.update("DELETE FROM trades WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);

        assertEquals(0, countByUser("trading_accounts", userId));
        assertEquals(0, countByUser("strategies", userId));
        assertEquals(0, countByUser("trades", userId));
    }

    private void assertColumnPrecision(
            DatabaseMetaData meta,
            String table,
            String column,
            int expectedPrecision,
            int expectedScale
    ) throws Exception {
        try (ResultSet rs = meta.getColumns(null, "public", table, column)) {
            assertTrue(rs.next(), "Expected column " + table + "." + column);
            String typeName = rs.getString("TYPE_NAME");
            assertEquals(
                    "numeric",
                    typeName != null ? typeName.toLowerCase(Locale.ROOT) : null,
                    "Expected NUMERIC for " + table + "." + column
            );
            assertEquals(expectedPrecision, rs.getInt("COLUMN_SIZE"), "Unexpected precision for " + table + "." + column);
            assertEquals(expectedScale, rs.getInt("DECIMAL_DIGITS"), "Unexpected scale for " + table + "." + column);
        }
    }

    private int countByUser(String table, UUID userId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", Integer.class, userId
        );
        return count != null ? count : -1;
    }

    private UUID insertUser(String email) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO users (
                    id, first_name, last_name, email, password_hash, role, enabled,
                    terms_accepted_at, terms_version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, "Test", "User", email, "$2a$10$testhashvalue000000000000000000000000000000000000000",
                "USER", true, ts(NOW), "1.0", ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertAccount(
            UUID userId,
            String name,
            String accountType,
            String currency,
            BigDecimal initialBalance,
            long nextTradeNumber
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trading_accounts (
                    id, user_id, name, broker, account_type, currency, initial_balance,
                    next_trade_number, archived, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, name, "Test Broker", accountType, currency, initialBalance,
                nextTradeNumber, false, ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertStrategy(UUID userId, String name) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO strategies (id, user_id, name, description, archived, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, name, "Test strategy", false, ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertOpenTrade(
            UUID userId,
            UUID accountId,
            UUID strategyId,
            Long tradeNumber,
            String instrument,
            String assetClass,
            String side,
            String entryPrice,
            String quantity,
            String fees,
            String swapFee,
            String plannedRisk
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trades (
                    id, user_id, account_id, strategy_id, trade_number, instrument, asset_class, side, status,
                    entry_price, quantity, fees, swap_fee, planned_risk, opened_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, accountId, strategyId, tradeNumber, instrument, assetClass, side,
                dec(entryPrice), dec(quantity), dec(fees), dec(swapFee), dec(plannedRisk),
                ts(OPENED_AT), ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertTradeRaw(
            UUID userId,
            UUID accountId,
            UUID strategyId,
            Long tradeNumber,
            String status,
            String entryPrice,
            String exitPrice,
            String quantity,
            String fees,
            String swapFee,
            String grossPnl,
            String netPnl,
            String plannedRisk,
            String rMultiple,
            Instant openedAt,
            Instant closedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trades (
                    id, user_id, account_id, strategy_id, trade_number, instrument, asset_class, side, status,
                    entry_price, exit_price, quantity, fees, swap_fee, gross_pnl, net_pnl, planned_risk,
                    r_multiple, opened_at, closed_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, accountId, strategyId, tradeNumber, "AAPL", "STOCK", "BUY", status,
                dec(entryPrice), dec(exitPrice), dec(quantity), dec(fees), dec(swapFee),
                dec(grossPnl), dec(netPnl), dec(plannedRisk), dec(rMultiple),
                ts(openedAt), ts(closedAt), ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertTradeWithPrices(
            UUID userId,
            UUID accountId,
            Long tradeNumber,
            String status,
            String entryPrice,
            String exitPrice,
            String stopLoss,
            String takeProfit,
            String grossPnl,
            String netPnl,
            Instant openedAt,
            Instant closedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trades (
                    id, user_id, account_id, strategy_id, trade_number, instrument, asset_class, side, status,
                    entry_price, exit_price, quantity, stop_loss, take_profit, fees, swap_fee,
                    gross_pnl, net_pnl, opened_at, closed_at, created_at, updated_at
                ) VALUES (?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, accountId, tradeNumber, "AAPL", "STOCK", "BUY", status,
                dec(entryPrice), dec(exitPrice), dec("1"), dec(stopLoss), dec(takeProfit),
                dec("0"), dec("0"), dec(grossPnl), dec(netPnl),
                ts(openedAt), ts(closedAt), ts(NOW), ts(NOW)
        );
        return id;
    }

    private static BigDecimal dec(String value) {
        return value != null ? new BigDecimal(value) : null;
    }

    private static Timestamp ts(Instant instant) {
        return instant != null ? Timestamp.from(instant) : null;
    }
}
