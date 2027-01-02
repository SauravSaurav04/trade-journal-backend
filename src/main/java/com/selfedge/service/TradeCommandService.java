package com.selfedge.service;

import com.selfedge.dto.trade.TradeCreateRequest;
import com.selfedge.dto.trade.TradeDetailResponse;
import com.selfedge.dto.trade.TradeUpdateRequest;
import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradeStatus;
import com.selfedge.entity.TradingAccount;
import com.selfedge.exception.InvalidRequestParameterException;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.exception.TradeStateConflictException;
import com.selfedge.repository.StrategyRepository;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradingAccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class TradeCommandService {

    private final TradeRepository tradeRepository;
    private final TradingAccountRepository tradingAccountRepository;
    private final StrategyRepository strategyRepository;

    public TradeCommandService(
            TradeRepository tradeRepository,
            TradingAccountRepository tradingAccountRepository,
            StrategyRepository strategyRepository
    ) {
        this.tradeRepository = tradeRepository;
        this.tradingAccountRepository = tradingAccountRepository;
        this.strategyRepository = strategyRepository;
    }

    @Transactional
    public TradeDetailResponse createTrade(UUID userId, TradeCreateRequest request) {
        if (request == null) {
            throw new InvalidRequestParameterException("Request body must not be null.");
        }
        if (request.accountId() == null) {
            throw new InvalidRequestParameterException("accountId is required.");
        }
        if (request.instrument() == null || request.instrument().isBlank()) {
            throw new InvalidRequestParameterException("instrument is required.");
        }
        if (request.side() == null) {
            throw new InvalidRequestParameterException("side is required.");
        }
        if (request.status() == null) {
            throw new InvalidRequestParameterException("status is required.");
        }
        if (request.quantity() == null) {
            throw new InvalidRequestParameterException("quantity is required.");
        }

        TradeStatus targetStatus = request.status();

        if (targetStatus == TradeStatus.OPEN) {
            if (request.exitPrice() != null) {
                throw new InvalidRequestParameterException("exitPrice must be null for OPEN trades.");
            }
            if (request.closedAt() != null) {
                throw new InvalidRequestParameterException("closedAt must be null for OPEN trades.");
            }
            if (request.grossPnl() != null) {
                throw new InvalidRequestParameterException("grossPnl must be null for OPEN trades.");
            }
            if (request.netPnl() != null) {
                throw new InvalidRequestParameterException("netPnl must be null for OPEN trades.");
            }
            if (request.rMultiple() != null) {
                throw new InvalidRequestParameterException("rMultiple must be null for OPEN trades.");
            }
        } else if (request.openedAt() != null
                && request.closedAt() != null
                && request.closedAt().isBefore(request.openedAt())) {
            throw new InvalidRequestParameterException("closedAt must not be earlier than openedAt.");
        }

        // Acquire a pessimistic write lock on the target account owned by the authenticated user
        // so cross-user IDs always return 404 and per-account trade numbering is concurrency-safe.
        TradingAccount account = tradingAccountRepository
                .findByIdAndUserIdForUpdate(request.accountId(), userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trading account was not found."));

        if (account.isArchived()) {
            throw new TradeStateConflictException(
                    "Cannot create trades in an archived trading account."
            );
        }

        Strategy strategy = null;
        if (request.strategyId() != null) {
            strategy = strategyRepository
                    .findByIdAndUserId(request.strategyId(), userId)
                    .orElseThrow(() -> new ResourceNotFoundException("Strategy was not found."));
        }

        AssetClass classifiedAssetClass = InstrumentClassifier.classify(request.instrument());

        Trade trade;
        try {
            long tradeNumber = account.allocateNextTradeNumber();
            trade = new Trade(
                    account.getUser(),
                    account,
                    strategy,
                    tradeNumber,
                    request.instrument(),
                    classifiedAssetClass,
                    request.side(),
                    request.entryPrice(),
                    request.quantity(),
                    request.stopLoss(),
                    request.takeProfit(),
                    request.fees(),
                    request.swapFee(),
                    request.plannedRisk(),
                    request.openedAt(),
                    normalizeOptionalNotes(request.notes())
            );

            if (targetStatus == TradeStatus.CLOSED) {
                trade.closeWithManualMetrics(
                        request.exitPrice(),
                        request.closedAt(),
                        request.grossPnl(),
                        request.netPnl(),
                        request.rMultiple()
                );
            }
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestParameterException(ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new TradeStateConflictException(ex.getMessage());
        }

        Trade saved = tradeRepository.saveAndFlush(trade);
        return TradeDetailResponse.from(saved);
    }

    @Transactional
    public TradeDetailResponse updateTrade(UUID userId, UUID tradeId, TradeUpdateRequest request) {
        if (request == null) {
            throw new InvalidRequestParameterException("Request body must not be null.");
        }

        // Verify ownership first so cross-user IDs always return 404 (never leak archived status).
        Trade trade = tradeRepository.findByIdAndUserIdWithDetails(tradeId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trade was not found."));

        if (trade.getAccount().isArchived()) {
            throw new TradeStateConflictException(
                    "Trades in an archived trading account are read-only and cannot be edited."
            );
        }

        String instrument = requireNonNullIfSpecified(
                request.isInstrumentSpecified(), request.getInstrument(), trade.getInstrument(), "instrument"
        );
        AssetClass assetClass = requireNonNullIfSpecified(
                request.isAssetClassSpecified(), request.getAssetClass(), trade.getAssetClass(), "assetClass"
        );
        TradeSide side = requireNonNullIfSpecified(
                request.isSideSpecified(), request.getSide(), trade.getSide(), "side"
        );
        TradeStatus targetStatus = requireNonNullIfSpecified(
                request.isStatusSpecified(), request.getStatus(), trade.getStatus(), "status"
        );
        BigDecimal entryPrice = request.isEntryPriceSpecified() ? request.getEntryPrice() : trade.getEntryPrice();
        BigDecimal exitPrice = request.isExitPriceSpecified() ? request.getExitPrice() : trade.getExitPrice();
        BigDecimal quantity = requireNonNullIfSpecified(
                request.isQuantitySpecified(), request.getQuantity(), trade.getQuantity(), "quantity"
        );
        BigDecimal stopLoss = request.isStopLossSpecified() ? request.getStopLoss() : trade.getStopLoss();
        BigDecimal takeProfit = request.isTakeProfitSpecified() ? request.getTakeProfit() : trade.getTakeProfit();
        BigDecimal fees = request.isFeesSpecified() ? request.getFees() : trade.getFees();
        BigDecimal swapFee = request.isSwapFeeSpecified() ? request.getSwapFee() : trade.getSwapFee();
        BigDecimal plannedRisk = request.isPlannedRiskSpecified() ? request.getPlannedRisk() : trade.getPlannedRisk();
        Instant openedAt = request.isOpenedAtSpecified() ? request.getOpenedAt() : trade.getOpenedAt();
        Instant closedAt = request.isClosedAtSpecified() ? request.getClosedAt() : trade.getClosedAt();
        String notes = request.isNotesSpecified() ? normalizeOptionalNotes(request.getNotes()) : trade.getNotes();

        if (trade.getStatus() == TradeStatus.CLOSED && targetStatus == TradeStatus.OPEN) {
            throw new TradeStateConflictException("Closed trades cannot be reopened.");
        }

        try {
            // Optional Trading Account transfer (same-currency, non-archived, unique trade_number)
            if (request.isAccountIdSpecified()) {
                UUID targetAccountId = request.getAccountId();
                if (targetAccountId == null) {
                    throw new InvalidRequestParameterException("accountId must not be null.");
                }
                if (!targetAccountId.equals(trade.getAccount().getId())) {
                    TradingAccount targetAccount = tradingAccountRepository
                            .findByIdAndUserId(targetAccountId, userId)
                            .orElseThrow(() -> new ResourceNotFoundException("Destination trading account was not found."));
                    if (targetAccount.isArchived()) {
                        throw new TradeStateConflictException(
                                "Cannot move a trade to an archived trading account."
                        );
                    }
                    if (!trade.getAccount().getCurrency().equals(targetAccount.getCurrency())) {
                        throw new TradeStateConflictException(
                                "Cross-currency account transfers are not allowed ("
                                        + trade.getAccount().getCurrency()
                                        + " to "
                                        + targetAccount.getCurrency()
                                        + ")."
                        );
                    }
                    boolean duplicateNumber = tradeRepository.existsByAccountIdAndTradeNumberAndIdNot(
                            targetAccount.getId(),
                            trade.getTradeNumber(),
                            trade.getId()
                    );
                    if (duplicateNumber) {
                        throw new TradeStateConflictException(
                                "The destination trading account already contains trade #"
                                        + trade.getTradeNumber()
                                        + "."
                        );
                    }
                    trade.transferAccount(targetAccount);
                }
            }

            // Optional Strategy assignment or clearing (explicit null clears)
            if (request.isStrategyIdSpecified()) {
                UUID targetStrategyId = request.getStrategyId();
                if (targetStrategyId == null) {
                    trade.assignStrategy(null);
                } else {
                    Strategy strategy = strategyRepository
                            .findByIdAndUserId(targetStrategyId, userId)
                            .orElseThrow(() -> new ResourceNotFoundException("Strategy was not found."));
                    trade.assignStrategy(strategy);
                }
            }

            trade.updateDetails(
                    instrument,
                    assetClass,
                    side,
                    targetStatus,
                    entryPrice,
                    exitPrice,
                    quantity,
                    stopLoss,
                    takeProfit,
                    fees,
                    swapFee,
                    plannedRisk,
                    openedAt,
                    closedAt,
                    notes,
                    request.isGrossPnlSpecified(),
                    request.getGrossPnl(),
                    request.isNetPnlSpecified(),
                    request.getNetPnl(),
                    request.isRMultipleSpecified(),
                    request.getRMultiple()
            );
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestParameterException(ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new TradeStateConflictException(ex.getMessage());
        }

        Trade saved = tradeRepository.saveAndFlush(trade);
        return TradeDetailResponse.from(saved);
    }

    private static <T> T requireNonNullIfSpecified(
            boolean specified,
            T requestedValue,
            T existingValue,
            String fieldName
    ) {
        if (!specified) {
            return existingValue;
        }
        if (requestedValue == null) {
            throw new InvalidRequestParameterException(fieldName + " must not be null.");
        }
        return requestedValue;
    }

    private static String normalizeOptionalNotes(String rawNotes) {
        if (rawNotes == null || rawNotes.isBlank()) {
            return null;
        }
        return rawNotes;
    }
}
