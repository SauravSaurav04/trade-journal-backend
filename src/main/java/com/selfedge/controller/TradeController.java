package com.selfedge.controller;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.trade.TradeCreateRequest;
import com.selfedge.dto.trade.TradeDetailResponse;
import com.selfedge.dto.trade.TradeSortDirection;
import com.selfedge.dto.trade.TradeSortField;
import com.selfedge.dto.trade.TradeUpdateRequest;
import com.selfedge.dto.trade.TradesPageResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.TradeCommandService;
import com.selfedge.service.TradeCsvExportService;
import com.selfedge.service.TradeCsvExportService.CsvExportResult;
import com.selfedge.service.TradeQueryService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trades")
public class TradeController {

    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final TradeQueryService tradeQueryService;
    private final TradeCommandService tradeCommandService;
    private final TradeCsvExportService tradeCsvExportService;

    public TradeController(
            TradeQueryService tradeQueryService,
            TradeCommandService tradeCommandService,
            TradeCsvExportService tradeCsvExportService
    ) {
        this.tradeQueryService = tradeQueryService;
        this.tradeCommandService = tradeCommandService;
        this.tradeCsvExportService = tradeCsvExportService;
    }

    @PostMapping
    public ResponseEntity<TradeDetailResponse> createTrade(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody TradeCreateRequest request
    ) {
        TradeDetailResponse created = tradeCommandService.createTrade(principal.userId(), request);
        return ResponseEntity.created(URI.create("/api/v1/trades/" + created.id())).body(created);
    }

    @GetMapping
    public ResponseEntity<TradesPageResponse> getTrades(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam UUID accountId,
            @RequestParam(required = false) DashboardDateRange dateRange,
            @RequestParam(required = false) String timezone,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) TradeSortField sortBy,
            @RequestParam(required = false) TradeSortDirection sortDir,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return ResponseEntity.ok(tradeQueryService.getTrades(
                principal.userId(),
                accountId,
                dateRange,
                timezone,
                fromDate,
                toDate,
                search,
                sortBy,
                sortDir,
                page,
                size
        ));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportTradesCsv(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam UUID accountId,
            @RequestParam(required = false) DashboardDateRange dateRange,
            @RequestParam(required = false) String timezone,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) TradeSortField sortBy,
            @RequestParam(required = false) TradeSortDirection sortDir
    ) {
        CsvExportResult result = tradeCsvExportService.exportTradesCsv(
                principal.userId(),
                accountId,
                dateRange,
                timezone,
                fromDate,
                toDate,
                search,
                sortBy,
                sortDir
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_CSV_UTF8);
        headers.setContentDisposition(ContentDisposition.attachment().filename(result.filename()).build());
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");

        return ResponseEntity.ok()
                .headers(headers)
                .body(result.content());
    }

    @GetMapping("/{tradeId}")
    public ResponseEntity<TradeDetailResponse> getTradeById(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId
    ) {
        return ResponseEntity.ok(tradeQueryService.getTradeById(
                principal.userId(),
                tradeId
        ));
    }

    @PatchMapping("/{tradeId}")
    public ResponseEntity<TradeDetailResponse> updateTrade(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId,
            @Valid @RequestBody TradeUpdateRequest request
    ) {
        return ResponseEntity.ok(tradeCommandService.updateTrade(
                principal.userId(),
                tradeId,
                request
        ));
    }
}
