package com.selfedge.dto.trade;

import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradeStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

public record TradeListItem(
        UUID id,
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
        Instant tradeDate
) {
    private static final int PRICE_QUANTITY_SCALE = 8;
    private static final int MONEY_SCALE = 4;

    public static TradeListItem from(Trade trade) {
        Strategy strategy = trade.getStrategy();
        Instant tradeDate = trade.getStatus() == TradeStatus.CLOSED && trade.getClosedAt() != null
                ? trade.getClosedAt()
                : trade.getOpenedAt();

        return new TradeListItem(
                trade.getId(),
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
                tradeDate
        );
    }

    private static String format(BigDecimal value, int scale) {
        return value != null ? value.setScale(scale, RoundingMode.HALF_UP).toPlainString() : null;
    }
}
