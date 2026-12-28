package com.selfedge.dto.dashboard;

import java.util.List;
import java.util.UUID;

public record PnlCurveResponse(
        UUID accountId,
        String currency,
        ResolvedDashboardPeriod period,
        String startingBalance,
        String endingBalance,
        List<PnlCurvePoint> points
) {
}
