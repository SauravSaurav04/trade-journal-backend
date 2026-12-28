package com.selfedge.dto.dashboard;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;

public record ResolvedDashboardPeriod(
        DashboardDateRange dateRange,
        String timezone,
        Instant from,
        Instant to
) {
    @JsonIgnore
    public boolean isAllTime() {
        return from == null && to == null;
    }
}
