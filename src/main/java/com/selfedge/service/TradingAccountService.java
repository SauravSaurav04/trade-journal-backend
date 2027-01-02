package com.selfedge.service;

import com.selfedge.dto.account.CreateTradingAccountRequest;
import com.selfedge.dto.account.TradingAccountListResponse;
import com.selfedge.dto.account.TradingAccountResponse;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.User;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeScreenshotRepository;
import com.selfedge.repository.TradingAccountRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.storage.ScreenshotStorage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

@Service
public class TradingAccountService {

    private final TradingAccountRepository tradingAccountRepository;
    private final UserRepository userRepository;
    private final TradeRepository tradeRepository;
    private final TradeScreenshotRepository tradeScreenshotRepository;
    private final ScreenshotStorage screenshotStorage;

    public TradingAccountService(
            TradingAccountRepository tradingAccountRepository,
            UserRepository userRepository,
            TradeRepository tradeRepository,
            TradeScreenshotRepository tradeScreenshotRepository,
            ScreenshotStorage screenshotStorage
    ) {
        this.tradingAccountRepository = tradingAccountRepository;
        this.userRepository = userRepository;
        this.tradeRepository = tradeRepository;
        this.tradeScreenshotRepository = tradeScreenshotRepository;
        this.screenshotStorage = screenshotStorage;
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
                request.broker(),
                request.accountType(),
                request.currency(),
                request.initialBalance()
        );

        TradingAccount saved = tradingAccountRepository.saveAndFlush(account);
        return TradingAccountResponse.from(saved);
    }

    /**
     * Permanently deletes a trading account owned by {@code userId} together with all of its
     * dependent trades and trade screenshots in a single transaction.
     *
     * <p>Deletes {@code trade_screenshots} and {@code trades} explicitly to satisfy
     * {@code fk_trades_account_owner (ON DELETE RESTRICT)} without altering existing migrations.
     * User-scoped strategies are intentionally preserved. Stored screenshot files are removed
     * only after the database transaction commits.
     */
    @Transactional
    public void deleteTradingAccount(UUID userId, UUID accountId) {
        // Lock and verify ownership first so cross-user IDs always return 404 and concurrent
        // trade creation cannot race with deletion.
        TradingAccount account = tradingAccountRepository
                .findByIdAndUserIdForUpdate(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trading account was not found."));

        List<String> storageKeys = tradeScreenshotRepository
                .findStoragePathsByUserIdAndAccountId(userId, accountId);

        tradeScreenshotRepository.deleteAllByUserIdAndAccountId(userId, accountId);
        tradeRepository.deleteAllByUserIdAndAccountId(userId, accountId);
        int deletedAccounts = tradingAccountRepository.deleteByIdAndUserId(account.getId(), userId);
        if (deletedAccounts == 0) {
            throw new ResourceNotFoundException("Trading account was not found.");
        }

        if (!storageKeys.isEmpty()) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        for (String key : storageKeys) {
                            screenshotStorage.delete(key);
                        }
                    }
                });
            } else {
                for (String key : storageKeys) {
                    screenshotStorage.delete(key);
                }
            }
        }
    }
}
