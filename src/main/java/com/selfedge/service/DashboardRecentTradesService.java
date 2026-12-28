package com.selfedge.service;

import com.selfedge.dto.dashboard.RecentTradeItem;
import com.selfedge.dto.dashboard.RecentTradesResponse;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class DashboardRecentTradesService {

    private static final int RECENT_TRADES_LIMIT = 5;

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;

    public DashboardRecentTradesService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
    }

    @Transactional(readOnly = true)
    public RecentTradesResponse getRecentTrades(UUID userId, UUID accountId) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trading account was not found."));

        List<RecentTradeItem> trades = tradeRepository
                .findRecentByUserIdAndAccountIdWithDetails(userId, accountId, PageRequest.of(0, RECENT_TRADES_LIMIT))
                .getContent()
                .stream()
                .map(RecentTradeItem::from)
                .toList();

        return new RecentTradesResponse(
                account.getId(),
                account.getCurrency(),
                trades
        );
    }
}
