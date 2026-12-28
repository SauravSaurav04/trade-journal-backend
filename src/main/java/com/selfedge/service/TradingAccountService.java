package com.selfedge.service;

import com.selfedge.dto.account.TradingAccountListResponse;
import com.selfedge.dto.account.TradingAccountResponse;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class TradingAccountService {

    private final TradingAccountRepository tradingAccountRepository;

    public TradingAccountService(TradingAccountRepository tradingAccountRepository) {
        this.tradingAccountRepository = tradingAccountRepository;
    }

    @Transactional(readOnly = true)
    public TradingAccountListResponse listTradingAccounts(UUID userId) {
        List<TradingAccountResponse> accounts = tradingAccountRepository
                .findAllByUserIdOrderByArchivedAscCreatedAtAscIdAsc(userId)
                .stream()
                .map(TradingAccountResponse::from)
                .toList();
        return new TradingAccountListResponse(accounts);
    }
}
