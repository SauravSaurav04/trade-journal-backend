package com.selfedge.controller;

import com.selfedge.dto.dashboard.RecentTradesResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.DashboardRecentTradesService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardRecentTradesController {

    private final DashboardRecentTradesService dashboardRecentTradesService;

    public DashboardRecentTradesController(DashboardRecentTradesService dashboardRecentTradesService) {
        this.dashboardRecentTradesService = dashboardRecentTradesService;
    }

    @GetMapping("/recent-trades")
    public ResponseEntity<RecentTradesResponse> getRecentTrades(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam UUID accountId
    ) {
        return ResponseEntity.ok(dashboardRecentTradesService.getRecentTrades(
                principal.userId(),
                accountId
        ));
    }
}
