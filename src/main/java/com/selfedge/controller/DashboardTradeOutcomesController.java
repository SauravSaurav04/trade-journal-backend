package com.selfedge.controller;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.TradeOutcomesResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.DashboardTradeOutcomesService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardTradeOutcomesController {

    private final DashboardTradeOutcomesService dashboardTradeOutcomesService;

    public DashboardTradeOutcomesController(DashboardTradeOutcomesService dashboardTradeOutcomesService) {
        this.dashboardTradeOutcomesService = dashboardTradeOutcomesService;
    }

    @GetMapping("/trade-outcomes")
    public ResponseEntity<TradeOutcomesResponse> getTradeOutcomes(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam UUID accountId,
            @RequestParam(required = false) DashboardDateRange dateRange,
            @RequestParam(required = false) String timezone,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        return ResponseEntity.ok(dashboardTradeOutcomesService.getTradeOutcomes(
                principal.userId(),
                accountId,
                dateRange,
                timezone,
                fromDate,
                toDate
        ));
    }
}
