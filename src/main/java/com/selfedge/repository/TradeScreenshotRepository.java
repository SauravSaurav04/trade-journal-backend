package com.selfedge.repository;

import com.selfedge.entity.ScreenshotCategory;
import com.selfedge.entity.ScreenshotTimeframe;
import com.selfedge.entity.TradeScreenshot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradeScreenshotRepository extends JpaRepository<TradeScreenshot, UUID> {

    Optional<TradeScreenshot> findByIdAndTradeIdAndUserId(UUID id, UUID tradeId, UUID userId);

    List<TradeScreenshot> findAllByTradeIdAndUserIdOrderByCreatedAtAscIdAsc(UUID tradeId, UUID userId);

    List<TradeScreenshot> findAllByTradeIdAndUserIdAndCategoryOrderByTimeframeAscCreatedAtAscIdAsc(
            UUID tradeId,
            UUID userId,
            ScreenshotCategory category
    );

    List<TradeScreenshot> findAllByTradeIdAndUserIdAndCategoryAndTimeframeOrderByCreatedAtAscIdAsc(
            UUID tradeId,
            UUID userId,
            ScreenshotCategory category,
            ScreenshotTimeframe timeframe
    );

    @Query("""
            SELECT s.category AS category, s.timeframe AS timeframe, COUNT(s) AS total
            FROM TradeScreenshot s
            WHERE s.trade.id = :tradeId
              AND s.user.id = :userId
            GROUP BY s.category, s.timeframe
            """)
    List<ScreenshotCountProjection> countByCategoryAndTimeframe(
            @Param("tradeId") UUID tradeId,
            @Param("userId") UUID userId
    );

    interface ScreenshotCountProjection {
        ScreenshotCategory getCategory();
        ScreenshotTimeframe getTimeframe();
        long getTotal();
    }
}
