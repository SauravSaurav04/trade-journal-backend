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
    void flywayAppliesV1AndV2Successfully() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, description, success FROM flyway_schema_history WHERE version IN ('1', '2') ORDER BY installed_rank"
        );

        assertEquals(2, history.size());
        assertEquals("1", history.get(0).get("version"));
        assertEquals(Boolean.TRUE, history.get(0).get("success"));
        assertEquals("2", history.get(1).get("version"));
        assertEquals("create trading tables", history.get(1).get("description"));
        assertEquals(Boolean.TRUE, history.get(1).get("success"));
    }

    @Test
    void createsExpectedTablesIndexesAndNumericPrecision() throws Exception {
        Set<String> tables = new HashSet<>();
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
            assertColumnPrecision(meta, "trades", "contract_multiplier", 19, 8);
            assertColumnPrecision(meta, "trades", "pnl_conversion_rate", 19, 8);
            assertColumnPrecision(meta, "trades", "stop_loss", 19, 8);
            assertColumnPrecision(meta, "trades", "take_profit", 19, 8);
            assertColumnPrecision(meta, "trades", "fees", 19, 4);
            assertColumnPrecision(meta, "trades", "gross_pnl", 19, 4);
            assertColumnPrecision(meta, "trades", "net_pnl", 19, 4);
            assertColumnPrecision(meta, "trades", "initial_risk_amount", 19, 4);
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
                    id, user_id, account_id, strategy_id, symbol, asset_class, direction, status,
                    entry_price, quantity, contract_multiplier, quote_currency, pnl_conversion_rate,
                    opened_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tradeId, userId, accountId, strategyId, "AAPL", "STOCK", "LONG", "OPEN",
                new BigDecimal("190.50000000"), new BigDecimal("10.00000000"),
                new BigDecimal("1.00000000"), "USD", new BigDecimal("1.00000000"),
                ts(OPENED_AT), ts(NOW), ts(NOW)
        );

        Map<String, Object> account = jdbcTemplate.queryForMap(
                "SELECT currency, initial_balance, archived FROM trading_accounts WHERE id = ?", accountId
        );
        assertEquals("USD", account.get("currency"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) account.get("initial_balance")));
        assertEquals(Boolean.FALSE, account.get("archived"));

        Boolean strategyArchived = jdbcTemplate.queryForObject(
                "SELECT archived FROM strategies WHERE id = ?", Boolean.class, strategyId
        );
        assertEquals(Boolean.FALSE, strategyArchived);

        BigDecimal fees = jdbcTemplate.queryForObject(
                "SELECT fees FROM trades WHERE id = ?", BigDecimal.class, tradeId
        );
        assertNotNull(fees);
        assertEquals(0, BigDecimal.ZERO.compareTo(fees));
    }

    @Test
    void rejectsInvalidTradingAccountValues() {
        UUID userId = insertUser("accounts@migration-test.local");

        for (String validType : List.of("LIVE", "PAPER", "FUNDED", "BACKTEST")) {
            insertAccount(userId, "Account " + validType, validType, "USD", BigDecimal.ZERO);
        }

        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Bad Type", "DEMO", "USD", BigDecimal.ZERO));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Lower Currency", "LIVE", "usd", BigDecimal.ZERO));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Short Currency", "LIVE", "US", BigDecimal.ZERO));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertAccount(userId, "Negative Balance", "LIVE", "USD", new BigDecimal("-0.01")));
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
    void rejectsInvalidTradeEnumsAndNumericConstraints() {
        UUID userId = insertUser("trades-checks@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"));

        for (String assetClass : List.of("STOCK", "OPTIONS", "FOREX", "CRYPTO", "FUTURES", "OTHER")) {
            insertOpenTrade(userId, accountId, null, "SYM", assetClass, "LONG",
                    "100", "1", "1", "USD", "1", "0", null);
        }
        insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "SHORT",
                "100", "1", "1", "USD", "1", "0", "0");

        // Invalid asset class, direction, status, quote currency
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "BOND", "LONG",
                        "100", "1", "1", "USD", "1", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "FLAT",
                        "100", "1", "1", "USD", "1", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "PENDING",
                        "100", null, "1", "1", "USD", "1", "0", null, null, null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "LONG",
                        "100", "1", "1", "usd", "1", "0", null));

        // Zero and negative quantity
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "LONG",
                        "100", "0", "1", "USD", "1", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "LONG",
                        "100", "-5", "1", "USD", "1", "0", null));

        // Zero and negative contract multiplier
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "OPTIONS", "LONG",
                        "100", "1", "0", "USD", "1", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "OPTIONS", "LONG",
                        "100", "1", "-100", "USD", "1", "0", null));

        // Zero and negative conversion rate
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "FOREX", "LONG",
                        "100", "1", "1", "EUR", "0", "0", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "FOREX", "LONG",
                        "100", "1", "1", "EUR", "-1.1", "0", null));

        // Negative fees and negative initial risk
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "LONG",
                        "100", "1", "1", "USD", "1", "-0.01", null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userId, accountId, null, "SYM", "STOCK", "LONG",
                        "100", "1", "1", "USD", "1", "0", "-10.00"));
    }

    @Test
    void enforcesPositivePriceConstraintsWhenProvided() {
        UUID userId = insertUser("prices@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"));

        // NULL exit_price (OPEN), stop_loss, and take_profit remain allowed
        UUID openNullLevels = insertTradeWithPrices(userId, accountId, "OPEN",
                "100.00", null, null, null, null, null, OPENED_AT, null);
        assertNotNull(openNullLevels);

        // Positive entry_price, exit_price, stop_loss, and take_profit succeed
        UUID closedPositiveLevels = insertTradeWithPrices(userId, accountId, "CLOSED",
                "100.00", "110.00", "95.00", "120.00", "10.00", "10.00", OPENED_AT, CLOSED_AT);
        assertNotNull(closedPositiveLevels);

        // Zero and negative entry_price rejected
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "OPEN",
                        "0", null, null, null, null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "OPEN",
                        "-10.50", null, null, null, null, null, OPENED_AT, null));

        // Zero and negative exit_price rejected when provided
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "CLOSED",
                        "100.00", "0", null, null, "-100.00", "-100.00", OPENED_AT, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "CLOSED",
                        "100.00", "-5.00", null, null, "-105.00", "-105.00", OPENED_AT, CLOSED_AT));

        // Zero and negative stop_loss rejected when provided
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "OPEN",
                        "100.00", null, "0", null, null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "OPEN",
                        "100.00", null, "-95.00", null, null, null, OPENED_AT, null));

        // Zero and negative take_profit rejected when provided
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "OPEN",
                        "100.00", null, null, "0", null, null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeWithPrices(userId, accountId, "OPEN",
                        "100.00", null, null, "-120.00", null, null, OPENED_AT, null));
    }

    @Test
    void preventsCrossUserTradingAccountReference() {
        UUID userA = insertUser("owner-a@migration-test.local");
        UUID userB = insertUser("owner-b@migration-test.local");
        UUID accountOwnedByA = insertAccount(userA, "User A Account", "LIVE", "USD", new BigDecimal("5000.0000"));

        assertThrows(DataIntegrityViolationException.class, () ->
                insertOpenTrade(userB, accountOwnedByA, null, "AAPL", "STOCK", "LONG",
                        "150", "10", "1", "USD", "1", "0", null));
    }

    @Test
    void preventsDeletingTradingAccountWithAssociatedTrades() {
        UUID userId = insertUser("account-restrict@migration-test.local");
        UUID accountWithTrades = insertAccount(userId, "Active Account", "LIVE", "USD", new BigDecimal("10000.0000"));
        UUID emptyAccount = insertAccount(userId, "Empty Account", "PAPER", "USD", BigDecimal.ZERO);
        UUID tradeId = insertOpenTrade(userId, accountWithTrades, null, "AAPL", "STOCK", "LONG",
                "190", "10", "1", "USD", "1", "0", "100.00");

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
        UUID accountId = insertAccount(userId, "Main", "PAPER", "USD", new BigDecimal("25000.0000"));
        UUID strategyId = insertStrategy(userId, "VWAP Reclaim");
        UUID tradeId = insertOpenTrade(userId, accountId, strategyId, "MSFT", "STOCK", "LONG",
                "420", "5", "1", "USD", "1", "1.50", "250.00");

        jdbcTemplate.update("DELETE FROM strategies WHERE id = ?", strategyId);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT user_id, strategy_id FROM trades WHERE id = ?", tradeId
        );
        assertEquals(userId, row.get("user_id"));
        assertNull(row.get("strategy_id"));
    }

    @Test
    void enforcesOpenAndClosedTradeLifecycleConstraints() {
        UUID userId = insertUser("lifecycle@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("10000.0000"));

        // Valid OPEN trade
        insertTradeRaw(userId, accountId, null, "OPEN",
                "100", null, "10", "1", "USD", "1", "2.00", null, null, "200.00", null, OPENED_AT, null);

        // OPEN trade with each forbidden closing column set
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "OPEN",
                        "100", "110", "10", "1", "USD", "1", "2.00", null, null, "200.00", null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "OPEN",
                        "100", null, "10", "1", "USD", "1", "2.00", null, null, "200.00", null, OPENED_AT, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "OPEN",
                        "100", null, "10", "1", "USD", "1", "2.00", "100.00", null, "200.00", null, OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "OPEN",
                        "100", null, "10", "1", "USD", "1", "2.00", null, "98.00", "200.00", null, OPENED_AT, null));

        // Valid CLOSED trade: (110 - 100) * 10 * 1 * 1 = 100 gross, 98 net, 98 / 200 = 0.4900 R
        UUID closedId = insertTradeRaw(userId, accountId, null, "CLOSED",
                "100", "110", "10", "1", "USD", "1", "2.00", "100.00", "98.00", "200.00", "0.4900",
                OPENED_AT, CLOSED_AT);
        assertNotNull(closedId);

        // CLOSED trade missing each required closing column
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "CLOSED",
                        "100", null, "10", "1", "USD", "1", "2.00", "100.00", "98.00", "200.00", null,
                        OPENED_AT, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "CLOSED",
                        "100", "110", "10", "1", "USD", "1", "2.00", "100.00", "98.00", "200.00", null,
                        OPENED_AT, null));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "CLOSED",
                        "100", "110", "10", "1", "USD", "1", "2.00", null, "98.00", "200.00", null,
                        OPENED_AT, CLOSED_AT));
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "CLOSED",
                        "100", "110", "10", "1", "USD", "1", "2.00", "100.00", null, "200.00", null,
                        OPENED_AT, CLOSED_AT));

        // CLOSED trade closed before opened
        assertThrows(DataIntegrityViolationException.class, () ->
                insertTradeRaw(userId, accountId, null, "CLOSED",
                        "100", "110", "10", "1", "USD", "1", "2.00", "100.00", "98.00", "200.00", null,
                        CLOSED_AT, OPENED_AT));
    }

    @Test
    void deletingUserRequiresRemovingTradesFirstThenCascadesToAccountsAndStrategies() {
        UUID userId = insertUser("cascade@migration-test.local");
        UUID accountId = insertAccount(userId, "Main", "LIVE", "USD", new BigDecimal("5000.0000"));
        UUID strategyId = insertStrategy(userId, "Momentum");
        insertOpenTrade(userId, accountId, strategyId, "NVDA", "STOCK", "LONG",
                "120", "10", "1", "USD", "1", "1.00", "100.00");

        assertEquals(1, countByUser("trading_accounts", userId));
        assertEquals(1, countByUser("strategies", userId));
        assertEquals(1, countByUser("trades", userId));

        // Delete trades explicitly first (direct user delete behavior with mixed CASCADE/RESTRICT
        // FK paths differs between H2 and PostgreSQL), then deleting the user cascades cleanly to
        // trading_accounts and strategies.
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
            BigDecimal initialBalance
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trading_accounts (
                    id, user_id, name, broker, account_type, currency, initial_balance, archived,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, name, "Test Broker", accountType, currency, initialBalance, false, ts(NOW), ts(NOW)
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
            String symbol,
            String assetClass,
            String direction,
            String entryPrice,
            String quantity,
            String contractMultiplier,
            String quoteCurrency,
            String conversionRate,
            String fees,
            String initialRisk
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trades (
                    id, user_id, account_id, strategy_id, symbol, asset_class, direction, status,
                    entry_price, quantity, contract_multiplier, quote_currency, pnl_conversion_rate,
                    fees, initial_risk_amount, opened_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, accountId, strategyId, symbol, assetClass, direction,
                dec(entryPrice), dec(quantity), dec(contractMultiplier), quoteCurrency, dec(conversionRate),
                dec(fees), dec(initialRisk), ts(OPENED_AT), ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertTradeRaw(
            UUID userId,
            UUID accountId,
            UUID strategyId,
            String status,
            String entryPrice,
            String exitPrice,
            String quantity,
            String contractMultiplier,
            String quoteCurrency,
            String conversionRate,
            String fees,
            String grossPnl,
            String netPnl,
            String initialRisk,
            String rMultiple,
            Instant openedAt,
            Instant closedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO trades (
                    id, user_id, account_id, strategy_id, symbol, asset_class, direction, status,
                    entry_price, exit_price, quantity, contract_multiplier, quote_currency, pnl_conversion_rate,
                    fees, gross_pnl, net_pnl, initial_risk_amount, r_multiple, opened_at, closed_at,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, accountId, strategyId, "AAPL", "STOCK", "LONG", status,
                dec(entryPrice), dec(exitPrice), dec(quantity), dec(contractMultiplier), quoteCurrency, dec(conversionRate),
                dec(fees), dec(grossPnl), dec(netPnl), dec(initialRisk), dec(rMultiple),
                ts(openedAt), ts(closedAt), ts(NOW), ts(NOW)
        );
        return id;
    }

    private UUID insertTradeWithPrices(
            UUID userId,
            UUID accountId,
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
                    id, user_id, account_id, strategy_id, symbol, asset_class, direction, status,
                    entry_price, exit_price, quantity, contract_multiplier, quote_currency, pnl_conversion_rate,
                    stop_loss, take_profit, fees, gross_pnl, net_pnl, opened_at, closed_at,
                    created_at, updated_at
                ) VALUES (?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, userId, accountId, "AAPL", "STOCK", "LONG", status,
                dec(entryPrice), dec(exitPrice), dec("1"), dec("1"), "USD", dec("1"),
                dec(stopLoss), dec(takeProfit), dec("0"), dec(grossPnl), dec(netPnl),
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
