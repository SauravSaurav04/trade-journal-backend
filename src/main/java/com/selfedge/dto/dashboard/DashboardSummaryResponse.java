package com.selfedge.dto.dashboard;

import java.util.UUID;

public record DashboardSummaryResponse(
        UUID accountId,
        String currency,
        ResolvedDashboardPeriod period,
        String netPnl,
        String grossPnl,
        String totalFees,
        String totalSwapFees,
        String winRate,
        String riskRewardRatio,
        String profitFactor,
        boolean profitFactorInfinite,
        long totalTrades,
        long totalClosedTrades,
        long openTradesCount,
        PerformanceSummary performance
) {
}
