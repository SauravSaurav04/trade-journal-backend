package com.selfedge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "trades")
public class Trade {

    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(4);
    private static final int MAX_SYMBOL_LENGTH = 32;
    private static final int CURRENCY_LENGTH = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private TradingAccount account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "strategy_id")
    private Strategy strategy;

    @Column(name = "symbol", nullable = false, length = 32)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_class", nullable = false, length = 32)
    private AssetClass assetClass;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, length = 16)
    private TradeDirection direction;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private TradeStatus status;

    @Column(name = "entry_price", nullable = false, precision = 19, scale = 8)
    private BigDecimal entryPrice;

    @Column(name = "exit_price", precision = 19, scale = 8)
    private BigDecimal exitPrice;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 8)
    private BigDecimal quantity;

    @Column(name = "contract_multiplier", nullable = false, precision = 19, scale = 8)
    private BigDecimal contractMultiplier;

    @Column(name = "quote_currency", nullable = false, length = 3)
    private String quoteCurrency;

    @Column(name = "pnl_conversion_rate", nullable = false, precision = 19, scale = 8)
    private BigDecimal pnlConversionRate;

    @Column(name = "stop_loss", precision = 19, scale = 8)
    private BigDecimal stopLoss;

    @Column(name = "take_profit", precision = 19, scale = 8)
    private BigDecimal takeProfit;

    @Column(name = "fees", nullable = false, precision = 19, scale = 4)
    private BigDecimal fees = ZERO_AMOUNT;

    @Column(name = "gross_pnl", precision = 19, scale = 4)
    private BigDecimal grossPnl;

    @Column(name = "net_pnl", precision = 19, scale = 4)
    private BigDecimal netPnl;

    @Column(name = "initial_risk_amount", precision = 19, scale = 4)
    private BigDecimal initialRiskAmount;

    @Column(name = "r_multiple", precision = 10, scale = 4)
    private BigDecimal rMultiple;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Trade() {
    }

    public Trade(
            User user,
            TradingAccount account,
            Strategy strategy,
            String symbol,
            AssetClass assetClass,
            TradeDirection direction,
            BigDecimal entryPrice,
            BigDecimal quantity,
            BigDecimal contractMultiplier,
            String quoteCurrency,
            BigDecimal pnlConversionRate,
            BigDecimal stopLoss,
            BigDecimal takeProfit,
            BigDecimal fees,
            BigDecimal initialRiskAmount,
            Instant openedAt,
            String notes
    ) {
        if (user == null) {
            throw new IllegalArgumentException("user must not be null.");
        }
        if (account == null) {
            throw new IllegalArgumentException("account must not be null.");
        }
        validateOwnership(user, account.getUser(), "Trading account");
        if (strategy != null) {
            validateOwnership(user, strategy.getUser(), "Strategy");
        }
        String trimmedSymbol = normalizeRequiredSymbol(symbol);
        if (assetClass == null) {
            throw new IllegalArgumentException("assetClass must not be null.");
        }
        if (direction == null) {
            throw new IllegalArgumentException("direction must not be null.");
        }
        requirePositive(entryPrice, "entryPrice");
        requirePositive(quantity, "quantity");
        requirePositive(contractMultiplier, "contractMultiplier");
        String normalizedQuoteCurrency = normalizeCurrency(quoteCurrency);
        if (normalizedQuoteCurrency == null || normalizedQuoteCurrency.length() != CURRENCY_LENGTH) {
            throw new IllegalArgumentException("quoteCurrency must be a 3-character code.");
        }
        requirePositive(pnlConversionRate, "pnlConversionRate");
        if (stopLoss != null) {
            requirePositive(stopLoss, "stopLoss");
        }
        if (takeProfit != null) {
            requirePositive(takeProfit, "takeProfit");
        }
        BigDecimal resolvedFees = fees != null ? fees : ZERO_AMOUNT;
        if (resolvedFees.signum() < 0) {
            throw new IllegalArgumentException("fees must not be negative.");
        }
        if (initialRiskAmount != null && initialRiskAmount.signum() < 0) {
            throw new IllegalArgumentException("initialRiskAmount must not be negative.");
        }
        if (openedAt == null) {
            throw new IllegalArgumentException("openedAt must not be null.");
        }

        this.user = user;
        this.account = account;
        this.strategy = strategy;
        this.symbol = trimmedSymbol;
        this.assetClass = assetClass;
        this.direction = direction;
        this.status = TradeStatus.OPEN;
        this.entryPrice = entryPrice;
        this.quantity = quantity;
        this.contractMultiplier = contractMultiplier;
        this.quoteCurrency = normalizedQuoteCurrency;
        this.pnlConversionRate = pnlConversionRate;
        this.stopLoss = stopLoss;
        this.takeProfit = takeProfit;
        this.fees = resolvedFees;
        this.initialRiskAmount = initialRiskAmount;
        this.openedAt = openedAt;
        this.notes = notes;
    }

    public static String normalizeCurrency(String rawCurrency) {
        return rawCurrency == null ? null : rawCurrency.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeRequiredSymbol(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol must not be blank.");
        }
        String trimmed = symbol.trim();
        if (trimmed.length() > MAX_SYMBOL_LENGTH) {
            throw new IllegalArgumentException("symbol must not exceed " + MAX_SYMBOL_LENGTH + " characters.");
        }
        return trimmed;
    }

    private static void requirePositive(BigDecimal value, String fieldName) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(fieldName + " must be greater than zero.");
        }
    }

    private static void validateOwnership(User tradeOwner, User resourceOwner, String resourceLabel) {
        if (resourceOwner == null) {
            throw new IllegalArgumentException(resourceLabel + " must have an owner.");
        }
        UUID tradeOwnerId = tradeOwner.getId();
        UUID resourceOwnerId = resourceOwner.getId();
        if (tradeOwnerId != null && resourceOwnerId != null) {
            if (!tradeOwnerId.equals(resourceOwnerId)) {
                throw new IllegalArgumentException(resourceLabel + " does not belong to the trade owner.");
            }
        } else if (tradeOwner != resourceOwner) {
            throw new IllegalArgumentException(resourceLabel + " does not belong to the trade owner.");
        }
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.quoteCurrency = normalizeCurrency(this.quoteCurrency);
        if (this.fees == null) {
            this.fees = ZERO_AMOUNT;
        }
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.quoteCurrency = normalizeCurrency(this.quoteCurrency);
        this.updatedAt = Instant.now();
    }

    public void close(
            BigDecimal exitPrice,
            Instant closedAt,
            BigDecimal grossPnl,
            BigDecimal netPnl,
            BigDecimal rMultiple
    ) {
        if (this.status == TradeStatus.CLOSED) {
            throw new IllegalStateException("Trade is already closed.");
        }
        requirePositive(exitPrice, "exitPrice");
        if (closedAt == null) {
            throw new IllegalArgumentException("closedAt must not be null.");
        }
        if (closedAt.isBefore(this.openedAt)) {
            throw new IllegalArgumentException("closedAt must not be earlier than openedAt.");
        }
        if (grossPnl == null) {
            throw new IllegalArgumentException("grossPnl must not be null.");
        }
        if (netPnl == null) {
            throw new IllegalArgumentException("netPnl must not be null.");
        }

        this.status = TradeStatus.CLOSED;
        this.exitPrice = exitPrice;
        this.closedAt = closedAt;
        this.grossPnl = grossPnl;
        this.netPnl = netPnl;
        this.rMultiple = rMultiple;
    }

    public void assignStrategy(Strategy strategy) {
        if (strategy != null) {
            validateOwnership(this.user, strategy.getUser(), "Strategy");
        }
        this.strategy = strategy;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public TradingAccount getAccount() {
        return account;
    }

    public Strategy getStrategy() {
        return strategy;
    }

    public String getSymbol() {
        return symbol;
    }

    public AssetClass getAssetClass() {
        return assetClass;
    }

    public TradeDirection getDirection() {
        return direction;
    }

    public TradeStatus getStatus() {
        return status;
    }

    public BigDecimal getEntryPrice() {
        return entryPrice;
    }

    public BigDecimal getExitPrice() {
        return exitPrice;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getContractMultiplier() {
        return contractMultiplier;
    }

    public String getQuoteCurrency() {
        return quoteCurrency;
    }

    public BigDecimal getPnlConversionRate() {
        return pnlConversionRate;
    }

    public BigDecimal getStopLoss() {
        return stopLoss;
    }

    public BigDecimal getTakeProfit() {
        return takeProfit;
    }

    public BigDecimal getFees() {
        return fees;
    }

    public BigDecimal getGrossPnl() {
        return grossPnl;
    }

    public BigDecimal getNetPnl() {
        return netPnl;
    }

    public BigDecimal getInitialRiskAmount() {
        return initialRiskAmount;
    }

    public BigDecimal getRMultiple() {
        return rMultiple;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
