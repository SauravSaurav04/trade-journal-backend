package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.PnlCurvePoint;
import com.selfedge.dto.dashboard.PnlCurveResponse;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeRepository.DailyPnlCurvePointProjection;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class DashboardPnlCurveService {

    private static final int MONEY_SCALE = 4;
    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(MONEY_SCALE);

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final DashboardDateRangeResolver dateRangeResolver;

    public DashboardPnlCurveService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository,
            DashboardDateRangeResolver dateRangeResolver
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
        this.dateRangeResolver = dateRangeResolver;
    }

    @Transactional(readOnly = true)
    public PnlCurveResponse getPnlCurve(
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

        List<DailyPnlCurvePointProjection> rows = period.isAllTime()
                ? tradeRepository.findDailyPnlCurveAllTime(userId, accountId, period.timezone(), startingBalance)
                : tradeRepository.findDailyPnlCurveInRange(
                        userId, accountId, period.timezone(), startingBalance, period.from(), period.to()
                );

        List<PnlCurvePoint> points = rows.stream()
                .map(row -> new PnlCurvePoint(
                        LocalDate.parse(row.getTradeDate()),
                        row.getTradeCount(),
                        formatMoney(row.getDailyNetPnl()),
                        formatMoney(row.getCumulativeNetPnl()),
                        formatMoney(row.getEquity())
                ))
                .toList();

        String startingBalanceStr = formatMoney(startingBalance);
        String endingBalanceStr = points.isEmpty()
                ? startingBalanceStr
                : points.get(points.size() - 1).equity();

        return new PnlCurveResponse(
                account.getId(),
                account.getCurrency(),
                period,
                startingBalanceStr,
                endingBalanceStr,
                points
        );
    }

    private static BigDecimal scaleMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
