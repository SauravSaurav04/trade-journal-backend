package com.selfedge.dto.trade;

import com.selfedge.entity.ScreenshotCategory;
import com.selfedge.entity.ScreenshotTimeframe;
import com.selfedge.entity.TradeScreenshot;

import java.time.Instant;
import java.util.UUID;

public record TradeScreenshotResponse(
        UUID id,
        UUID tradeId,
        ScreenshotCategory category,
        ScreenshotTimeframe timeframe,
        String originalFilename,
        String contentType,
        long fileSize,
        Integer width,
        Integer height,
        Instant createdAt,
        String contentUrl
) {
    public static TradeScreenshotResponse from(TradeScreenshot screenshot) {
        UUID tradeId = screenshot.getTrade().getId();
        UUID id = screenshot.getId();
        return new TradeScreenshotResponse(
                id,
                tradeId,
                screenshot.getCategory(),
                screenshot.getTimeframe(),
                screenshot.getOriginalFilename(),
                screenshot.getContentType(),
                screenshot.getFileSize(),
                screenshot.getImageWidth(),
                screenshot.getImageHeight(),
                screenshot.getCreatedAt(),
                "/api/v1/trades/" + tradeId + "/screenshots/" + id + "/content"
        );
    }
}
