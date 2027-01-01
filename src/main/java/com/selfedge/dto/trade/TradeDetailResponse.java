package com.selfedge.dto.trade;

import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradeStatus;
import com.selfedge.entity.TradingAccount;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

public record TradeDetailResponse(
        UUID id,
        UUID accountId,
        String accountName,
        boolean accountArchived,
        String currency,
        Long tradeNumber,
        String instrument,
        AssetClass assetClass,
        TradeSide side,
        TradeStatus status,
        UUID strategyId,
        String strategyName,
        String entryPrice,
        String exitPrice,
        String quantity,
        String stopLoss,
        String takeProfit,
        String fees,
        String swapFee,
        String plannedRisk,
        String grossPnl,
        String netPnl,
        String rMultiple,
        Instant openedAt,
        Instant closedAt,
        Instant tradeDate,
        String notes,
        Instant createdAt,
        Instant updatedAt
) {
    private static final int PRICE_QUANTITY_SCALE = 8;
    private static final int MONEY_SCALE = 4;

    public static TradeDetailResponse from(Trade trade) {
        TradingAccount account = trade.getAccount();
        Strategy strategy = trade.getStrategy();
        Instant tradeDate = trade.getStatus() == TradeStatus.CLOSED && trade.getClosedAt() != null
                ? trade.getClosedAt()
                : trade.getOpenedAt();

        return new TradeDetailResponse(
                trade.getId(),
                account.getId(),
                account.getName(),
                account.isArchived(),
                account.getCurrency(),
                trade.getTradeNumber(),
                trade.getInstrument(),
                trade.getAssetClass(),
                trade.getSide(),
                trade.getStatus(),
                strategy != null ? strategy.getId() : null,
                strategy != null ? strategy.getName() : null,
                format(trade.getEntryPrice(), PRICE_QUANTITY_SCALE),
                format(trade.getExitPrice(), PRICE_QUANTITY_SCALE),
                format(trade.getQuantity(), PRICE_QUANTITY_SCALE),
                format(trade.getStopLoss(), PRICE_QUANTITY_SCALE),
                format(trade.getTakeProfit(), PRICE_QUANTITY_SCALE),
                format(trade.getFees(), MONEY_SCALE),
                format(trade.getSwapFee(), MONEY_SCALE),
                format(trade.getPlannedRisk(), MONEY_SCALE),
                format(trade.getGrossPnl(), MONEY_SCALE),
                format(trade.getNetPnl(), MONEY_SCALE),
                format(trade.getRMultiple(), MONEY_SCALE),
                trade.getOpenedAt(),
                trade.getClosedAt(),
                tradeDate,
                trade.getNotes(),
                trade.getCreatedAt(),
                trade.getUpdatedAt()
        );
    }

    private static String format(BigDecimal value, int scale) {
        return value != null ? value.setScale(scale, RoundingMode.HALF_UP).toPlainString() : null;
    }
}
