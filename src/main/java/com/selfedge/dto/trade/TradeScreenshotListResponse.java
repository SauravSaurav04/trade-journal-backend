package com.selfedge.dto.trade;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record TradeScreenshotListResponse(
        UUID tradeId,
        List<TradeScreenshotResponse> screenshots,
        Map<String, Long> entryCounts,
        Map<String, Long> exitCounts,
        long entryTotal,
        long exitTotal
) {
}
