package com.selfedge.repository;

import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradeRepository extends JpaRepository<Trade, UUID> {

    Optional<Trade> findByIdAndUserId(UUID id, UUID userId);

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
                    ORDER BY t.openedAt DESC, t.id DESC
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

    long countByUserIdAndAccountIdAndStatus(UUID userId, UUID accountId, TradeStatus status);

    long countByUserIdAndStrategyId(UUID userId, UUID strategyId);
}
