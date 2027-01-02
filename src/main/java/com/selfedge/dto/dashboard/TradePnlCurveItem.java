package com.selfedge.dto.dashboard;

import java.time.Instant;
import java.util.UUID;

public record TradePnlCurveItem(
        UUID id,
        Long tradeNumber,
        String instrument,
        String netPnl,
        Instant closedAt
) {
}
