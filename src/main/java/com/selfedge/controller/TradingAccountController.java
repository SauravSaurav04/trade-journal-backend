package com.selfedge.controller;

import com.selfedge.dto.account.CreateTradingAccountRequest;
import com.selfedge.dto.account.TradingAccountListResponse;
import com.selfedge.dto.account.TradingAccountResponse;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.TradingAccountService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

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

    @PostMapping
    public ResponseEntity<TradingAccountResponse> createTradingAccount(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody CreateTradingAccountRequest request
    ) {
        TradingAccountResponse created = tradingAccountService.createTradingAccount(
                principal.userId(),
                request
        );
        return ResponseEntity
                .created(URI.create("/api/v1/trading-accounts/" + created.id()))
                .body(created);
    }

    @DeleteMapping("/{accountId}")
    public ResponseEntity<Void> deleteTradingAccount(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID accountId
    ) {
        tradingAccountService.deleteTradingAccount(principal.userId(), accountId);
        return ResponseEntity.noContent().build();
    }
}
