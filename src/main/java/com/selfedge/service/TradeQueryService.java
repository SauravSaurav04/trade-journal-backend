package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.dto.trade.TradeDetailResponse;
import com.selfedge.dto.trade.TradeListItem;
import com.selfedge.dto.trade.TradeSortDirection;
import com.selfedge.dto.trade.TradeSortField;
import com.selfedge.dto.trade.TradesPageResponse;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.InvalidRequestParameterException;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeSearchQuery;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class TradeQueryService {

    private static final int DEFAULT_PAGE = 0;
    private static final int DEFAULT_SIZE = 10;
    private static final int MIN_SIZE = 1;
    private static final int MAX_SIZE = 100;
    private static final int MAX_SEARCH_LENGTH = 100;

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final DashboardDateRangeResolver dateRangeResolver;

    public TradeQueryService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository,
            DashboardDateRangeResolver dateRangeResolver
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
        this.dateRangeResolver = dateRangeResolver;
    }

    @Transactional(readOnly = true)
    public TradesPageResponse getTrades(
            UUID userId,
            UUID accountId,
            DashboardDateRange dateRange,
            String timezone,
            LocalDate fromDate,
            LocalDate toDate,
            String search,
            TradeSortField sortBy,
            TradeSortDirection sortDir,
            Integer page,
            Integer size
    ) {
        DashboardDateRange effectiveRange = dateRange != null ? dateRange : DashboardDateRange.ALL_TIME;
        ResolvedDashboardPeriod period = dateRangeResolver.resolve(effectiveRange, timezone, fromDate, toDate);

        int effectivePage = page != null ? page : DEFAULT_PAGE;
        int effectiveSize = size != null ? size : DEFAULT_SIZE;
        validatePagination(effectivePage, effectiveSize);

        String normalizedSearch = normalizeAndValidateSearch(search);
        TradeSortField effectiveSortBy = sortBy != null ? sortBy : TradeSortField.TRADE_NUMBER;
        TradeSortDirection effectiveSortDir = sortDir != null ? sortDir : TradeSortDirection.DESC;

        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trading account was not found."));

        TradeSearchQuery searchQuery = new TradeSearchQuery(
                userId,
                accountId,
                period.from(),
                period.to(),
                normalizedSearch,
                effectiveSortBy,
                effectiveSortDir
        );

        Page<Trade> tradePage = tradeRepository.findPageBySearchQuery(
                searchQuery,
                PageRequest.of(effectivePage, effectiveSize)
        );

        List<TradeListItem> items = tradePage.getContent()
                .stream()
                .map(TradeListItem::from)
                .toList();

        return new TradesPageResponse(
                account.getId(),
                account.getCurrency(),
                account.isArchived(),
                period,
                normalizedSearch,
                effectiveSortBy,
                effectiveSortDir,
                tradePage.getNumber(),
                tradePage.getSize(),
                tradePage.getTotalElements(),
                tradePage.getTotalPages(),
                items
        );
    }

    @Transactional(readOnly = true)
    public TradeDetailResponse getTradeById(UUID userId, UUID tradeId) {
        Trade trade = tradeRepository.findByIdAndUserIdWithDetails(tradeId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trade was not found."));
        return TradeDetailResponse.from(trade);
    }

    private void validatePagination(int page, int size) {
        if (page < 0) {
            throw new InvalidRequestParameterException("page must be greater than or equal to 0.");
        }
        if (size < MIN_SIZE || size > MAX_SIZE) {
            throw new InvalidRequestParameterException(
                    "size must be between " + MIN_SIZE + " and " + MAX_SIZE + "."
            );
        }
        if ((long) page * size > Integer.MAX_VALUE) {
            throw new InvalidRequestParameterException("page offset exceeds supported range.");
        }
    }

    static String normalizeAndValidateSearch(String rawSearch) {
        if (rawSearch == null) {
            return null;
        }
        String trimmed = rawSearch.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_SEARCH_LENGTH) {
            throw new InvalidRequestParameterException(
                    "search must not exceed " + MAX_SEARCH_LENGTH + " characters."
            );
        }
        return trimmed;
    }
}
