package com.selfedge.dto.dashboard;

import java.util.List;
import java.util.UUID;

public record TradePnlCurveResponse(
        UUID accountId,
        String currency,
        ResolvedDashboardPeriod period,
        List<TradePnlCurveItem> trades
) {
}
