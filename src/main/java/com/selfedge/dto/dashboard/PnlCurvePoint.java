package com.selfedge.dto.dashboard;

import java.time.LocalDate;

public record PnlCurvePoint(
        LocalDate date,
        long tradeCount,
        String dailyNetPnl,
        String cumulativeNetPnl,
        String equity
) {
}
