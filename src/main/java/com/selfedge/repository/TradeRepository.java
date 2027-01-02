package com.selfedge.repository;

import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradeRepository extends JpaRepository<Trade, UUID>, TradeRepositoryCustom {

    Optional<Trade> findByIdAndUserId(UUID id, UUID userId);

    boolean existsByAccountIdAndTradeNumberAndIdNot(UUID accountId, Long tradeNumber, UUID id);

    @EntityGraph(attributePaths = {"account", "strategy"})
    @Query("""
            SELECT t FROM Trade t
            WHERE t.id = :id
              AND t.user.id = :userId
            """)
    Optional<Trade> findByIdAndUserIdWithDetails(
            @Param("id") UUID id,
            @Param("userId") UUID userId
    );

    List<Trade> findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(UUID userId, UUID accountId);

    Page<Trade> findAllByUserIdOrderByOpenedAtDescIdDesc(UUID userId, Pageable pageable);

    Page<Trade> findAllByUserIdAndAccountIdOrderByOpenedAtDescIdDesc(UUID userId, UUID accountId, Pageable pageable);

    /**
     * Fetches a bounded page of recent trades for an account along with {@code account} and
     * nullable {@code strategy} associations to avoid N+1 queries and {@code LazyInitializationException}
     * under {@code open-in-view: false}, without loading the {@code user} association.
     */
    @EntityGraph(attributePaths = {"account", "strategy"})
    @Query(
            value = """
                    SELECT t FROM Trade t
                    WHERE t.user.id = :userId
                      AND t.account.id = :accountId
                    ORDER BY t.tradeNumber DESC,
                             t.id DESC
                    """,
            countQuery = """
                    SELECT COUNT(t) FROM Trade t
                    WHERE t.user.id = :userId
                      AND t.account.id = :accountId
                    """
    )
    Page<Trade> findRecentByUserIdAndAccountIdWithDetails(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            Pageable pageable
    );

    List<Trade> findAllByUserIdAndStatusOrderByOpenedAtDescIdDesc(UUID userId, TradeStatus status);

    List<Trade> findAllByUserIdAndAccountIdAndStatusOrderByOpenedAtDescIdDesc(
            UUID userId,
            UUID accountId,
            TradeStatus status
    );

    List<Trade> findAllByUserIdAndStrategyIdOrderByOpenedAtDescIdDesc(UUID userId, UUID strategyId);

    @Query("""
            SELECT t FROM Trade t
            WHERE t.user.id = :userId
              AND t.openedAt >= :from
              AND t.openedAt < :to
            ORDER BY t.openedAt DESC, t.id DESC
            """)
    List<Trade> findAllByUserOpenedInRange(
            @Param("userId") UUID userId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query("""
            SELECT t FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
              AND t.openedAt >= :from
              AND t.openedAt < :to
            ORDER BY t.openedAt DESC, t.id DESC
            """)
    List<Trade> findAllByUserAndAccountOpenedInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query("""
            SELECT t FROM Trade t
            WHERE t.user.id = :userId
              AND t.status = com.selfedge.entity.TradeStatus.CLOSED
              AND t.closedAt >= :from
              AND t.closedAt < :to
            ORDER BY t.closedAt DESC, t.id DESC
            """)
    List<Trade> findAllByUserClosedInRange(
            @Param("userId") UUID userId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query("""
            SELECT t FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
              AND t.status = com.selfedge.entity.TradeStatus.CLOSED
              AND t.closedAt >= :from
              AND t.closedAt < :to
            ORDER BY t.closedAt DESC, t.id DESC
            """)
    List<Trade> findAllByUserAndAccountClosedInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    long countByUserIdAndAccountId(UUID userId, UUID accountId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            DELETE FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
            """)
    int deleteAllByUserIdAndAccountId(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId
    );

    long countByUserIdAndAccountIdAndStatus(UUID userId, UUID accountId, TradeStatus status);

    @Query("""
            SELECT COUNT(t)
            FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
              AND t.status = com.selfedge.entity.TradeStatus.OPEN
              AND t.openedAt >= :from
              AND t.openedAt < :to
            """)
    long countOpenTradesOpenedInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    long countByUserIdAndStrategyId(UUID userId, UUID strategyId);

    @Query("""
            SELECT COALESCE(SUM(t.netPnl), 0)
            FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
              AND t.status = com.selfedge.entity.TradeStatus.CLOSED
              AND t.netPnl IS NOT NULL
              AND t.closedAt < :before
            """)
    BigDecimal sumClosedNetPnlBefore(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("before") Instant before
    );

    @Query(
            value = """
                    SELECT
                        COUNT(*) AS totalClosedTrades,
                        COUNT(t.net_pnl) AS closedWithPnlCount,
                        COALESCE(SUM(t.net_pnl), 0) AS netPnl,
                        COALESCE(SUM(t.gross_pnl), 0) AS grossPnl,
                        COALESCE(SUM(t.fees), 0) AS totalFees,
                        COALESCE(SUM(t.swap_fee), 0) AS totalSwapFees,
                        COALESCE(SUM(CASE WHEN t.net_pnl > 0 THEN 1 ELSE 0 END), 0) AS wins,
                        COALESCE(SUM(CASE WHEN t.net_pnl < 0 THEN 1 ELSE 0 END), 0) AS losses,
                        COALESCE(SUM(CASE WHEN t.net_pnl = 0 THEN 1 ELSE 0 END), 0) AS breakEven,
                        COALESCE(SUM(CASE WHEN t.net_pnl > 0 THEN t.net_pnl ELSE 0 END), 0) AS grossProfit,
                        COALESCE(SUM(CASE WHEN t.net_pnl < 0 THEN -t.net_pnl ELSE 0 END), 0) AS grossLoss
                    FROM trades t
                    WHERE t.user_id = :userId
                      AND t.account_id = :accountId
                      AND t.status = 'CLOSED'
                      AND t.closed_at >= :from
                      AND t.closed_at < :to
                    """,
            nativeQuery = true
    )
    ClosedTradeSummaryProjection aggregateClosedSummaryInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query(
            value = """
                    SELECT
                        COUNT(*) AS totalClosedTrades,
                        COUNT(t.net_pnl) AS closedWithPnlCount,
                        COALESCE(SUM(t.net_pnl), 0) AS netPnl,
                        COALESCE(SUM(t.gross_pnl), 0) AS grossPnl,
                        COALESCE(SUM(t.fees), 0) AS totalFees,
                        COALESCE(SUM(t.swap_fee), 0) AS totalSwapFees,
                        COALESCE(SUM(CASE WHEN t.net_pnl > 0 THEN 1 ELSE 0 END), 0) AS wins,
                        COALESCE(SUM(CASE WHEN t.net_pnl < 0 THEN 1 ELSE 0 END), 0) AS losses,
                        COALESCE(SUM(CASE WHEN t.net_pnl = 0 THEN 1 ELSE 0 END), 0) AS breakEven,
                        COALESCE(SUM(CASE WHEN t.net_pnl > 0 THEN t.net_pnl ELSE 0 END), 0) AS grossProfit,
                        COALESCE(SUM(CASE WHEN t.net_pnl < 0 THEN -t.net_pnl ELSE 0 END), 0) AS grossLoss
                    FROM trades t
                    WHERE t.user_id = :userId
                      AND t.account_id = :accountId
                      AND t.status = 'CLOSED'
                    """,
            nativeQuery = true
    )
    ClosedTradeSummaryProjection aggregateClosedSummaryAllTime(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId
    );

    @Query(
            value = """
                    WITH equity_curve AS (
                        SELECT
                            t.closed_at,
                            t.id,
                            CAST(:startingBalance AS NUMERIC(38,4))
                                + SUM(t.net_pnl) OVER (
                                    ORDER BY t.closed_at ASC, t.id ASC
                                    ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                                ) AS equity
                        FROM trades t
                        WHERE t.user_id = :userId
                          AND t.account_id = :accountId
                          AND t.status = 'CLOSED'
                          AND t.closed_at IS NOT NULL
                          AND t.net_pnl IS NOT NULL
                          AND t.closed_at >= :from
                          AND t.closed_at < :to
                    ),
                    drawdowns AS (
                        SELECT
                            equity,
                            GREATEST(
                                CAST(:startingBalance AS NUMERIC(38,4)),
                                MAX(equity) OVER (
                                    ORDER BY closed_at ASC, id ASC
                                    ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                                )
                            ) AS peak
                        FROM equity_curve
                    )
                    SELECT
                        COALESCE(MAX(CASE WHEN peak - equity > 0 THEN peak - equity ELSE 0 END), 0) AS maxDrawdownAmount,
                        MAX(CASE WHEN peak > 0 THEN CAST((peak - equity) * 100 AS NUMERIC(38,10)) / peak ELSE NULL END) AS maxDrawdownPercent
                    FROM drawdowns
                    """,
            nativeQuery = true
    )
    MaxDrawdownProjection calculateMaxDrawdownInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("startingBalance") BigDecimal startingBalance,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query(
            value = """
                    WITH equity_curve AS (
                        SELECT
                            t.closed_at,
                            t.id,
                            CAST(:startingBalance AS NUMERIC(38,4))
                                + SUM(t.net_pnl) OVER (
                                    ORDER BY t.closed_at ASC, t.id ASC
                                    ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                                ) AS equity
                        FROM trades t
                        WHERE t.user_id = :userId
                          AND t.account_id = :accountId
                          AND t.status = 'CLOSED'
                          AND t.closed_at IS NOT NULL
                          AND t.net_pnl IS NOT NULL
                    ),
                    drawdowns AS (
                        SELECT
                            equity,
                            GREATEST(
                                CAST(:startingBalance AS NUMERIC(38,4)),
                                MAX(equity) OVER (
                                    ORDER BY closed_at ASC, id ASC
                                    ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                                )
                            ) AS peak
                        FROM equity_curve
                    )
                    SELECT
                        COALESCE(MAX(CASE WHEN peak - equity > 0 THEN peak - equity ELSE 0 END), 0) AS maxDrawdownAmount,
                        MAX(CASE WHEN peak > 0 THEN CAST((peak - equity) * 100 AS NUMERIC(38,10)) / peak ELSE NULL END) AS maxDrawdownPercent
                    FROM drawdowns
                    """,
            nativeQuery = true
    )
    MaxDrawdownProjection calculateMaxDrawdownAllTime(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("startingBalance") BigDecimal startingBalance
    );

    interface ClosedTradeSummaryProjection {
        long getTotalClosedTrades();
        long getClosedWithPnlCount();
        BigDecimal getNetPnl();
        BigDecimal getGrossPnl();
        BigDecimal getTotalFees();
        BigDecimal getTotalSwapFees();
        long getWins();
        long getLosses();
        long getBreakEven();
        BigDecimal getGrossProfit();
        BigDecimal getGrossLoss();
    }

    interface MaxDrawdownProjection {
        BigDecimal getMaxDrawdownAmount();
        BigDecimal getMaxDrawdownPercent();
    }

    // Inline derived tables are used instead of a WITH CTE to avoid H2 2.5.x caching
    // the first bound :timezone value across reused prepared statements while keeping
    // identical PostgreSQL 16 query semantics and execution.
    @Query(
            value = """
                    SELECT
                        daily.tradeDate AS tradeDate,
                        daily.tradeCount AS tradeCount,
                        daily.dailyNetPnl AS dailyNetPnl,
                        SUM(daily.dailyNetPnl) OVER (
                            ORDER BY daily.tradeDate ASC
                            ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                        ) AS cumulativeNetPnl,
                        CAST(:startingBalance AS NUMERIC(38,4))
                            + SUM(daily.dailyNetPnl) OVER (
                                ORDER BY daily.tradeDate ASC
                                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                            ) AS equity
                    FROM (
                        SELECT
                            localized.tradeDate AS tradeDate,
                            COUNT(*) AS tradeCount,
                            COALESCE(SUM(localized.netPnl), 0) AS dailyNetPnl
                        FROM (
                            SELECT
                                TO_CHAR(t.closed_at AT TIME ZONE :timezone, 'YYYY-MM-DD') AS tradeDate,
                                t.net_pnl AS netPnl
                            FROM trades t
                            WHERE t.user_id = :userId
                              AND t.account_id = :accountId
                              AND t.status = 'CLOSED'
                              AND t.closed_at IS NOT NULL
                              AND t.net_pnl IS NOT NULL
                              AND t.closed_at >= :from
                              AND t.closed_at < :to
                        ) localized
                        GROUP BY localized.tradeDate
                    ) daily
                    ORDER BY daily.tradeDate ASC
                    """,
            nativeQuery = true
    )
    List<DailyPnlCurvePointProjection> findDailyPnlCurveInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("timezone") String timezone,
            @Param("startingBalance") BigDecimal startingBalance,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query(
            value = """
                    SELECT
                        daily.tradeDate AS tradeDate,
                        daily.tradeCount AS tradeCount,
                        daily.dailyNetPnl AS dailyNetPnl,
                        SUM(daily.dailyNetPnl) OVER (
                            ORDER BY daily.tradeDate ASC
                            ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                        ) AS cumulativeNetPnl,
                        CAST(:startingBalance AS NUMERIC(38,4))
                            + SUM(daily.dailyNetPnl) OVER (
                                ORDER BY daily.tradeDate ASC
                                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                            ) AS equity
                    FROM (
                        SELECT
                            localized.tradeDate AS tradeDate,
                            COUNT(*) AS tradeCount,
                            COALESCE(SUM(localized.netPnl), 0) AS dailyNetPnl
                        FROM (
                            SELECT
                                TO_CHAR(t.closed_at AT TIME ZONE :timezone, 'YYYY-MM-DD') AS tradeDate,
                                t.net_pnl AS netPnl
                            FROM trades t
                            WHERE t.user_id = :userId
                              AND t.account_id = :accountId
                              AND t.status = 'CLOSED'
                              AND t.closed_at IS NOT NULL
                              AND t.net_pnl IS NOT NULL
                        ) localized
                        GROUP BY localized.tradeDate
                    ) daily
                    ORDER BY daily.tradeDate ASC
                    """,
            nativeQuery = true
    )
    List<DailyPnlCurvePointProjection> findDailyPnlCurveAllTime(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("timezone") String timezone,
            @Param("startingBalance") BigDecimal startingBalance
    );

    interface DailyPnlCurvePointProjection {
        String getTradeDate();
        long getTradeCount();
        BigDecimal getDailyNetPnl();
        BigDecimal getCumulativeNetPnl();
        BigDecimal getEquity();
    }

    @Query("""
            SELECT
                t.id AS id,
                t.tradeNumber AS tradeNumber,
                t.instrument AS instrument,
                t.netPnl AS netPnl,
                t.closedAt AS closedAt
            FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
              AND t.status = com.selfedge.entity.TradeStatus.CLOSED
              AND t.netPnl IS NOT NULL
              AND t.closedAt IS NOT NULL
              AND t.closedAt >= :from
              AND t.closedAt < :to
            ORDER BY t.closedAt ASC, t.id ASC
            """)
    List<TradePnlCurvePointProjection> findClosedTradePnlCurveInRange(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query("""
            SELECT
                t.id AS id,
                t.tradeNumber AS tradeNumber,
                t.instrument AS instrument,
                t.netPnl AS netPnl,
                t.closedAt AS closedAt
            FROM Trade t
            WHERE t.user.id = :userId
              AND t.account.id = :accountId
              AND t.status = com.selfedge.entity.TradeStatus.CLOSED
              AND t.netPnl IS NOT NULL
            ORDER BY CASE WHEN t.closedAt IS NULL THEN 1 ELSE 0 END ASC,
                     t.closedAt ASC,
                     t.tradeNumber ASC,
                     t.id ASC
            """)
    List<TradePnlCurvePointProjection> findClosedTradePnlCurveAllTime(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId
    );

    interface TradePnlCurvePointProjection {
        UUID getId();
        Long getTradeNumber();
        String getInstrument();
        BigDecimal getNetPnl();
        Instant getClosedAt();
    }
}
