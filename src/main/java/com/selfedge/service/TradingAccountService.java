package com.selfedge.service;

import com.selfedge.dto.account.CreateTradingAccountRequest;
import com.selfedge.dto.account.TradingAccountListResponse;
import com.selfedge.dto.account.TradingAccountResponse;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.User;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradingAccountRepository;
import com.selfedge.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class TradingAccountService {

    private final TradingAccountRepository tradingAccountRepository;
    private final UserRepository userRepository;

    public TradingAccountService(
            TradingAccountRepository tradingAccountRepository,
            UserRepository userRepository
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.userRepository = userRepository;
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

    @Transactional
    public TradingAccountResponse createTradingAccount(UUID userId, CreateTradingAccountRequest request) {
        User owner = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User was not found."));

        TradingAccount account = new TradingAccount(
                owner,
                request.name(),
                null,
                request.accountType(),
                request.currency(),
                request.initialBalance()
        );

        TradingAccount saved = tradingAccountRepository.saveAndFlush(account);
        return TradingAccountResponse.from(saved);
    }
}
