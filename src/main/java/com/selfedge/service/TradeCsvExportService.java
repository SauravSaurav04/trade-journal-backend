package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.dto.trade.TradeSortDirection;
import com.selfedge.dto.trade.TradeSortField;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeSearchQuery;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Service
public class TradeCsvExportService {

    private static final int PRICE_QUANTITY_SCALE = 8;
    private static final int MONEY_SCALE = 4;
    private static final String CRLF = "\r\n";
    private static final DateTimeFormatter FILE_DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

    private static final String CSV_HEADER = String.join(",",
            "Trade #",
            "Instrument",
            "Asset Class",
            "Side",
            "Status",
            "Strategy",
            "Currency",
            "Quantity",
            "Fees",
            "Swap Fee",
            "Entry Price",
            "Exit Price",
            "Stop Loss",
            "Take Profit",
            "Planned Risk",
            "Gross P&L",
            "Net P&L",
            "R Multiple",
            "Opened At (UTC)",
            "Closed At (UTC)",
            "Notes"
    );

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final DashboardDateRangeResolver dateRangeResolver;

    public TradeCsvExportService(
            TradingAccountRepository tradingAccountRepository,
            TradeRepository tradeRepository,
            DashboardDateRangeResolver dateRangeResolver
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.tradeRepository = tradeRepository;
        this.dateRangeResolver = dateRangeResolver;
    }

    @Transactional(readOnly = true)
    public CsvExportResult exportTradesCsv(
            UUID userId,
            UUID accountId,
            DashboardDateRange dateRange,
            String timezone,
            LocalDate fromDate,
            LocalDate toDate,
            String search,
            TradeSortField sortBy,
            TradeSortDirection sortDir
    ) {
        DashboardDateRange effectiveRange = dateRange != null ? dateRange : DashboardDateRange.ALL_TIME;
        ResolvedDashboardPeriod period = dateRangeResolver.resolve(effectiveRange, timezone, fromDate, toDate);
        String normalizedSearch = TradeQueryService.normalizeAndValidateSearch(search);
        TradeSortField effectiveSortBy = sortBy != null ? sortBy : TradeSortField.TRADE_NUMBER;
        TradeSortDirection effectiveSortDir = sortDir != null ? sortDir : TradeSortDirection.DESC;

        // Archived accounts remain readable for CSV export; cross-user/missing returns 404.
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

        List<Trade> trades = tradeRepository.findAllBySearchQuery(searchQuery);
        String csv = buildCsvContent(trades, account.getCurrency());
        String filename = buildSafeFilename(account.getName());

        return new CsvExportResult(filename, csv.getBytes(StandardCharsets.UTF_8));
    }

    private String buildCsvContent(List<Trade> trades, String currency) {
        StringBuilder sb = new StringBuilder(Math.max(256, trades.size() * 160));
        sb.append(CSV_HEADER).append(CRLF);

        for (Trade trade : trades) {
            Strategy strategy = trade.getStrategy();
            String[] fields = {
                    String.valueOf(trade.getTradeNumber()),
                    escapeTextCell(trade.getInstrument()),
                    trade.getAssetClass().name(),
                    trade.getSide().name(),
                    trade.getStatus().name(),
                    escapeTextCell(strategy != null ? strategy.getName() : null),
                    escapeTextCell(currency),
                    formatDecimal(trade.getQuantity(), PRICE_QUANTITY_SCALE),
                    formatDecimal(trade.getFees(), MONEY_SCALE),
                    formatDecimal(trade.getSwapFee(), MONEY_SCALE),
                    formatDecimal(trade.getEntryPrice(), PRICE_QUANTITY_SCALE),
                    formatDecimal(trade.getExitPrice(), PRICE_QUANTITY_SCALE),
                    formatDecimal(trade.getStopLoss(), PRICE_QUANTITY_SCALE),
                    formatDecimal(trade.getTakeProfit(), PRICE_QUANTITY_SCALE),
                    formatDecimal(trade.getPlannedRisk(), MONEY_SCALE),
                    formatDecimal(trade.getGrossPnl(), MONEY_SCALE),
                    formatDecimal(trade.getNetPnl(), MONEY_SCALE),
                    formatDecimal(trade.getRMultiple(), MONEY_SCALE),
                    formatInstant(trade.getOpenedAt()),
                    formatInstant(trade.getClosedAt()),
                    escapeTextCell(trade.getNotes())
            };
            sb.append(String.join(",", fields)).append(CRLF);
        }

        return sb.toString();
    }

    /**
     * Escapes text fields per RFC 4180 and neutralizes spreadsheet formula injection
     * (OWASP: leading =, +, -, @, tab, or carriage return, including after leading spaces).
     */
    static String escapeTextCell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String sanitized = isFormulaRisk(value) ? "'" + value : value;
        if (sanitized.indexOf(',') >= 0
                || sanitized.indexOf('"') >= 0
                || sanitized.indexOf('\n') >= 0
                || sanitized.indexOf('\r') >= 0) {
            return "\"" + sanitized.replace("\"", "\"\"") + "\"";
        }
        return sanitized;
    }

    private static boolean isFormulaRisk(String value) {
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            return true;
        }
        String trimmedLeading = value.stripLeading();
        if (trimmedLeading.isEmpty()) {
            return false;
        }
        char firstNonWhitespace = trimmedLeading.charAt(0);
        return firstNonWhitespace == '='
                || firstNonWhitespace == '+'
                || firstNonWhitespace == '-'
                || firstNonWhitespace == '@';
    }

    private static String formatDecimal(BigDecimal value, int scale) {
        return value != null ? value.setScale(scale, RoundingMode.HALF_UP).toPlainString() : "";
    }

    private static String formatInstant(Instant instant) {
        return instant != null ? instant.toString() : "";
    }

    private static String buildSafeFilename(String accountName) {
        String raw = accountName != null ? accountName : "account";
        String slug = raw.trim()
                .replaceAll("[^a-zA-Z0-9_-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            slug = "account";
        }
        if (slug.length() > 40) {
            slug = slug.substring(0, 40);
        }
        String dateStamp = LocalDate.now(ZoneOffset.UTC).format(FILE_DATE_FORMATTER);
        return "trades-" + slug.toLowerCase(java.util.Locale.ROOT) + "-" + dateStamp + ".csv";
    }

    public record CsvExportResult(String filename, byte[] content) {
    }
}
