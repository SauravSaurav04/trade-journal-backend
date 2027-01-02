package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.dto.dashboard.TradeOutcomesResponse;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeRepository.ClosedTradeSummaryProjection;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.UUID;

@Service
public class DashboardTradeOutcomesService {

    private static final int MONEY_SCALE = 4;
    private static final int RATIO_SCALE = 2;
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final DashboardDateRangeResolver dateRangeResolver;

    public DashboardTradeOutcomesService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository,
            DashboardDateRangeResolver dateRangeResolver
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
        this.dateRangeResolver = dateRangeResolver;
    }

    @Transactional(readOnly = true)
    public TradeOutcomesResponse getTradeOutcomes(
            UUID userId,
            UUID accountId,
            DashboardDateRange dateRange,
            String timezone,
            LocalDate fromDate,
            LocalDate toDate
    ) {
        ResolvedDashboardPeriod period = dateRangeResolver.resolve(dateRange, timezone, fromDate, toDate);

        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trading account was not found."));

        ClosedTradeSummaryProjection agg = period.isAllTime()
                ? tradeRepository.aggregateClosedSummaryAllTime(userId, accountId)
                : tradeRepository.aggregateClosedSummaryInRange(userId, accountId, period.from(), period.to());

        long totalClosedTrades = agg.getTotalClosedTrades();
        long closedWithPnlCount = agg.getClosedWithPnlCount();
        long wins = agg.getWins();
        long losses = agg.getLosses();
        long breakEven = agg.getBreakEven();
        BigDecimal grossProfit = scaleMoney(agg.getGrossProfit());
        BigDecimal grossLoss = scaleMoney(agg.getGrossLoss());

        String winPercent = calculatePercent(wins, closedWithPnlCount);
        String lossPercent = calculatePercent(losses, closedWithPnlCount);
        String breakEvenPercent = calculatePercent(breakEven, closedWithPnlCount);

        String averageWin = wins == 0
                ? null
                : formatMoney(grossProfit.divide(BigDecimal.valueOf(wins), MONEY_SCALE, RoundingMode.HALF_UP));

        String averageLoss = losses == 0
                ? null
                : formatMoney(grossLoss.divide(BigDecimal.valueOf(losses), MONEY_SCALE, RoundingMode.HALF_UP));

        return new TradeOutcomesResponse(
                account.getId(),
                account.getCurrency(),
                period,
                totalClosedTrades,
                wins,
                losses,
                breakEven,
                winPercent,
                lossPercent,
                breakEvenPercent,
                averageWin,
                averageLoss,
                formatMoney(grossProfit),
                formatMoney(grossLoss)
        );
    }

    private static String calculatePercent(long count, long total) {
        if (total == 0) {
            return null;
        }
        return BigDecimal.valueOf(count)
                .multiply(ONE_HUNDRED)
                .divide(BigDecimal.valueOf(total), RATIO_SCALE, RoundingMode.HALF_UP)
                .toPlainString();
    }

    private static BigDecimal scaleMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
