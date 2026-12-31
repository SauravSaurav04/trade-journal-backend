package com.selfedge.controller;

import com.selfedge.dto.account.TradingAccountListResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.TradingAccountService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trading-accounts")
public class TradingAccountController {

    private final TradingAccountService tradingAccountService;

    public TradingAccountController(TradingAccountService tradingAccountService) {
        this.tradingAccountService = tradingAccountService;
    }

    @GetMapping
    public ResponseEntity<TradingAccountListResponse> listTradingAccounts(
            @AuthenticationPrincipal AuthenticatedUser principal
    ) {
        return ResponseEntity.ok(tradingAccountService.listTradingAccounts(principal.userId()));
    }
}
