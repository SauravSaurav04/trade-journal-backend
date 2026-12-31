package com.selfedge.dto.dashboard;

import java.util.List;
import java.util.UUID;

public record RecentTradesResponse(
        UUID accountId,
        String currency,
        List<RecentTradeItem> trades
) {
}
