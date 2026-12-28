package com.selfedge.dto.dashboard;

import java.util.UUID;

public record TradeOutcomesResponse(
        UUID accountId,
        String currency,
        ResolvedDashboardPeriod period,
        long totalClosedTrades,
        long wins,
        long losses,
        long breakEven,
        String winPercent,
        String lossPercent,
        String breakEvenPercent,
        String averageWin,
        String averageLoss,
        String grossProfit,
        String grossLoss
) {
}
