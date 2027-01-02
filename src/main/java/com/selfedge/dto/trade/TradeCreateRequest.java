package com.selfedge.dto.trade;

import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradeStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Creation payload for {@code POST /api/v1/trades} under the V4 schema contract.
 *
 * <p>Required fields: {@code accountId}, {@code instrument}, {@code side}, {@code status},
 * and {@code quantity} (&gt; 0).
 * {@code userId} is derived from the authenticated security context.
 * {@code tradeNumber} is allocated server-side per trading account.
 * {@code assetClass} is inferred server-side via {@code InstrumentClassifier}.
 *
 * <p>For {@code OPEN} trades, all five closing fields ({@code exitPrice}, {@code closedAt},
 * {@code grossPnl}, {@code netPnl}, {@code rMultiple}) must be {@code null}.
 * For {@code CLOSED} trades, all five closing fields are independently optional and never
 * automatically calculated.
 */
public record TradeCreateRequest(
        @NotNull(message = "accountId is required.")
        UUID accountId,

        UUID strategyId,

        @NotBlank(message = "instrument is required.")
        @Size(max = 32, message = "instrument must not exceed 32 characters.")
        String instrument,

        @NotNull(message = "side is required.")
        TradeSide side,

        @NotNull(message = "status is required.")
        TradeStatus status,

        @Positive(message = "entryPrice must be greater than zero.")
        BigDecimal entryPrice,

        @Positive(message = "exitPrice must be greater than zero.")
        BigDecimal exitPrice,

        @NotNull(message = "quantity is required.")
        @Positive(message = "quantity must be greater than zero.")
        BigDecimal quantity,

        @Positive(message = "stopLoss must be greater than zero.")
        BigDecimal stopLoss,

        @Positive(message = "takeProfit must be greater than zero.")
        BigDecimal takeProfit,

        @DecimalMin(value = "0.0", message = "fees must not be negative.")
        BigDecimal fees,

        BigDecimal swapFee,

        @DecimalMin(value = "0.0", message = "plannedRisk must not be negative.")
        BigDecimal plannedRisk,

        BigDecimal grossPnl,

        BigDecimal netPnl,

        BigDecimal rMultiple,

        Instant openedAt,

        Instant closedAt,

        @Size(max = 10000, message = "notes must not exceed 10000 characters.")
        String notes
) {
}
