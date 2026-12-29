package com.selfedge.controller;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.TradePnlCurveResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.DashboardTradePnlCurveService;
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
public class DashboardTradePnlCurveController {

    private final DashboardTradePnlCurveService dashboardTradePnlCurveService;

    public DashboardTradePnlCurveController(DashboardTradePnlCurveService dashboardTradePnlCurveService) {
        this.dashboardTradePnlCurveService = dashboardTradePnlCurveService;
    }

    @GetMapping("/trade-pnl-curve")
    public ResponseEntity<TradePnlCurveResponse> getTradePnlCurve(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam UUID accountId,
            @RequestParam(required = false) DashboardDateRange dateRange,
            @RequestParam(required = false) String timezone,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        return ResponseEntity.ok(dashboardTradePnlCurveService.getTradePnlCurve(
                principal.userId(),
                accountId,
                dateRange,
                timezone,
                fromDate,
                toDate
        ));
    }
}
