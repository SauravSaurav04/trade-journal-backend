package com.selfedge.repository;

import com.selfedge.dto.trade.TradeSortDirection;
import com.selfedge.dto.trade.TradeSortField;

import java.time.Instant;
import java.util.UUID;

public record TradeSearchQuery(
        UUID userId,
        UUID accountId,
        Instant from,
        Instant to,
        String search,
        TradeSortField sortBy,
        TradeSortDirection sortDir
) {
}
