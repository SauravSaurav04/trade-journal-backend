package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.DashboardSummaryResponse;
import com.selfedge.dto.dashboard.PerformanceSummary;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.entity.TradeStatus;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeRepository.ClosedTradeSummaryProjection;
import com.selfedge.repository.TradeRepository.MaxDrawdownProjection;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.UUID;

@Service
public class DashboardSummaryService {

    private static final int MONEY_SCALE = 4;
    private static final int RATIO_SCALE = 2;
    private static final int INTERMEDIATE_SCALE = 10;
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(MONEY_SCALE);
    private static final BigDecimal ZERO_RATIO = BigDecimal.ZERO.setScale(RATIO_SCALE);

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final DashboardDateRangeResolver dateRangeResolver;

    public DashboardSummaryService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository,
            DashboardDateRangeResolver dateRangeResolver
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
        this.dateRangeResolver = dateRangeResolver;
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary(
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

        BigDecimal initialBalance = scaleMoney(account.getInitialBalance());
        BigDecimal priorRealizedPnl = period.isAllTime()
                ? ZERO_MONEY
                : scaleMoney(tradeRepository.sumClosedNetPnlBefore(userId, accountId, period.from()));
        BigDecimal startingBalance = scaleMoney(initialBalance.add(priorRealizedPnl));

        ClosedTradeSummaryProjection agg = period.isAllTime()
                ? tradeRepository.aggregateClosedSummaryAllTime(userId, accountId)
                : tradeRepository.aggregateClosedSummaryInRange(userId, accountId, period.from(), period.to());

        long totalClosedTrades = agg.getTotalClosedTrades();
        long closedWithPnlCount = agg.getClosedWithPnlCount();
        long wins = agg.getWins();
        long losses = agg.getLosses();
        BigDecimal netPnl = scaleMoney(agg.getNetPnl());
        BigDecimal grossPnl = scaleMoney(agg.getGrossPnl());
        BigDecimal totalFees = scaleMoney(agg.getTotalFees());
        BigDecimal totalSwapFees = scaleMoney(agg.getTotalSwapFees());
        BigDecimal grossProfit = scaleMoney(agg.getGrossProfit());
        BigDecimal grossLoss = scaleMoney(agg.getGrossLoss());
        BigDecimal endingBalance = scaleMoney(startingBalance.add(netPnl));

        String winRate = closedWithPnlCount == 0
                ? null
                : formatRatio(BigDecimal.valueOf(wins)
                        .multiply(ONE_HUNDRED)
                        .divide(BigDecimal.valueOf(closedWithPnlCount), RATIO_SCALE, RoundingMode.HALF_UP));

        String riskRewardRatio = calculateRiskRewardRatio(wins, losses, grossProfit, grossLoss);

        ProfitFactorResult profitFactorResult = calculateProfitFactor(grossProfit, grossLoss);

        String expectancy = closedWithPnlCount == 0
                ? null
                : formatMoney(netPnl.divide(BigDecimal.valueOf(closedWithPnlCount), MONEY_SCALE, RoundingMode.HALF_UP));

        String returnPercent = startingBalance.signum() <= 0
                ? null
                : formatRatio(netPnl
                        .multiply(ONE_HUNDRED)
                        .divide(startingBalance, RATIO_SCALE, RoundingMode.HALF_UP));

        BigDecimal maxDrawdownAmount;
        String maxDrawdownPercent;
        if (closedWithPnlCount == 0) {
            maxDrawdownAmount = ZERO_MONEY;
            maxDrawdownPercent = startingBalance.signum() > 0 ? ZERO_RATIO.toPlainString() : null;
        } else {
            MaxDrawdownProjection drawdown = period.isAllTime()
                    ? tradeRepository.calculateMaxDrawdownAllTime(userId, accountId, startingBalance)
                    : tradeRepository.calculateMaxDrawdownInRange(
                            userId, accountId, startingBalance, period.from(), period.to()
                    );
            BigDecimal rawDrawdownAmount = drawdown != null ? drawdown.getMaxDrawdownAmount() : null;
            BigDecimal rawDrawdownPercent = drawdown != null ? drawdown.getMaxDrawdownPercent() : null;
            if (rawDrawdownAmount == null) {
                maxDrawdownAmount = ZERO_MONEY;
                maxDrawdownPercent = startingBalance.signum() > 0 ? ZERO_RATIO.toPlainString() : null;
            } else {
                maxDrawdownAmount = scaleMoney(rawDrawdownAmount);
                maxDrawdownPercent = rawDrawdownPercent != null
                        ? formatRatio(rawDrawdownPercent)
                        : (startingBalance.signum() > 0 ? ZERO_RATIO.toPlainString() : null);
            }
        }

        long openTradesCount = period.isAllTime()
                ? tradeRepository.countByUserIdAndAccountIdAndStatus(
                        userId, accountId, TradeStatus.OPEN
                )
                : tradeRepository.countOpenTradesOpenedInRange(
                        userId, accountId, period.from(), period.to()
                );

        long totalTrades = totalClosedTrades + openTradesCount;

        PerformanceSummary performance = new PerformanceSummary(
                formatMoney(startingBalance),
                formatMoney(endingBalance),
                expectancy,
                returnPercent,
                formatMoney(maxDrawdownAmount),
                maxDrawdownPercent
        );

        return new DashboardSummaryResponse(
                account.getId(),
                account.getCurrency(),
                period,
                formatMoney(netPnl),
                formatMoney(grossPnl),
                formatMoney(totalFees),
                formatMoney(totalSwapFees),
                winRate,
                riskRewardRatio,
                profitFactorResult.value(),
                profitFactorResult.infinite(),
                totalTrades,
                totalClosedTrades,
                openTradesCount,
                performance
        );
    }

    private String calculateRiskRewardRatio(long wins, long losses, BigDecimal grossProfit, BigDecimal grossLoss) {
        if (wins == 0 || losses == 0) {
            return null;
        }
        BigDecimal avgWin = grossProfit.divide(BigDecimal.valueOf(wins), INTERMEDIATE_SCALE, RoundingMode.HALF_UP);
        BigDecimal avgLoss = grossLoss.divide(BigDecimal.valueOf(losses), INTERMEDIATE_SCALE, RoundingMode.HALF_UP);
        if (avgLoss.signum() == 0) {
            return null;
        }
        return formatRatio(avgWin.divide(avgLoss, RATIO_SCALE, RoundingMode.HALF_UP));
    }

    private ProfitFactorResult calculateProfitFactor(BigDecimal grossProfit, BigDecimal grossLoss) {
        if (grossLoss.signum() == 0) {
            return new ProfitFactorResult(null, grossProfit.signum() > 0);
        }
        return new ProfitFactorResult(
                formatRatio(grossProfit.divide(grossLoss, RATIO_SCALE, RoundingMode.HALF_UP)),
                false
        );
    }

    private static BigDecimal scaleMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatRatio(BigDecimal value) {
        return value.setScale(RATIO_SCALE, RoundingMode.HALF_UP).toPlainString();
    }

    private record ProfitFactorResult(String value, boolean infinite) {
    }
}
