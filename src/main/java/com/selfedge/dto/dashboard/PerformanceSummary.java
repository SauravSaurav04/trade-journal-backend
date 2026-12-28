package com.selfedge.dto.dashboard;

public record PerformanceSummary(
        String startingBalance,
        String endingBalance,
        String expectancy,
        String returnPercent,
        String maxDrawdownAmount,
        String maxDrawdownPercent
) {
}
