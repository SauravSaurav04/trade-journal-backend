package com.selfedge.dto.trade;

import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;

import java.util.List;
import java.util.UUID;

public record TradesPageResponse(
        UUID accountId,
        String currency,
        boolean accountArchived,
        ResolvedDashboardPeriod period,
        String search,
        TradeSortField sortBy,
        TradeSortDirection sortDir,
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<TradeListItem> trades
) {
}
