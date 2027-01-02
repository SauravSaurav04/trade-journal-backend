package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.dto.dashboard.TradePnlCurveItem;
import com.selfedge.dto.dashboard.TradePnlCurveResponse;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeRepository.TradePnlCurvePointProjection;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class DashboardTradePnlCurveService {

    private static final int MONEY_SCALE = 4;

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final DashboardDateRangeResolver dateRangeResolver;

    public DashboardTradePnlCurveService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository,
            DashboardDateRangeResolver dateRangeResolver
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
        this.dateRangeResolver = dateRangeResolver;
    }

    @Transactional(readOnly = true)
    public TradePnlCurveResponse getTradePnlCurve(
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

        List<TradePnlCurvePointProjection> rows = period.isAllTime()
                ? tradeRepository.findClosedTradePnlCurveAllTime(userId, accountId)
                : tradeRepository.findClosedTradePnlCurveInRange(userId, accountId, period.from(), period.to());

        List<TradePnlCurveItem> trades = rows.stream()
                .map(row -> new TradePnlCurveItem(
                        row.getId(),
                        row.getTradeNumber(),
                        row.getInstrument(),
                        formatMoney(row.getNetPnl()),
                        row.getClosedAt()
                ))
                .toList();

        return new TradePnlCurveResponse(
                account.getId(),
                account.getCurrency(),
                period,
                trades
        );
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
