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
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(
        name = "trading_accounts",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_trading_accounts_id_user",
                columnNames = {"id", "user_id"}
        )
)
public class TradingAccount {

    private static final BigDecimal ZERO_BALANCE = BigDecimal.ZERO.setScale(4);
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_BROKER_LENGTH = 100;
    private static final int CURRENCY_LENGTH = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "broker", length = 100)
    private String broker;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 32)
    private TradingAccountType accountType;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "USD";

    @Column(name = "initial_balance", nullable = false, precision = 19, scale = 4)
    private BigDecimal initialBalance = ZERO_BALANCE;

    @Column(name = "next_trade_number", nullable = false)
    private long nextTradeNumber = 1L;

    @Column(name = "archived", nullable = false)
    private boolean archived = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TradingAccount() {
    }

    public TradingAccount(
            User user,
            String name,
            String broker,
            TradingAccountType accountType,
            String currency,
            BigDecimal initialBalance
    ) {
        if (user == null) {
            throw new IllegalArgumentException("user must not be null.");
        }
        String trimmedName = normalizeRequiredText(name, "name", MAX_NAME_LENGTH);
        String trimmedBroker = normalizeOptionalText(broker, "broker", MAX_BROKER_LENGTH);
        if (accountType == null) {
            throw new IllegalArgumentException("accountType must not be null.");
        }
        String normalizedCurrency = normalizeCurrency(currency != null ? currency : "USD");
        if (normalizedCurrency == null || normalizedCurrency.length() != CURRENCY_LENGTH) {
            throw new IllegalArgumentException("currency must be a 3-character code.");
        }
        BigDecimal resolvedBalance = initialBalance != null ? initialBalance : ZERO_BALANCE;
        if (resolvedBalance.signum() < 0) {
            throw new IllegalArgumentException("initialBalance must not be negative.");
        }

        this.user = user;
        this.name = trimmedName;
        this.broker = trimmedBroker;
        this.accountType = accountType;
        this.currency = normalizedCurrency;
        this.initialBalance = resolvedBalance;
        this.nextTradeNumber = 1L;
        this.archived = false;
    }

    public static String normalizeCurrency(String rawCurrency) {
        return rawCurrency == null ? null : rawCurrency.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeRequiredText(String value, String fieldName, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank.");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + " must not exceed " + maxLength + " characters.");
        }
        return trimmed;
    }

    private static String normalizeOptionalText(String value, String fieldName, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + " must not exceed " + maxLength + " characters.");
        }
        return trimmed;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.currency = normalizeCurrency(this.currency != null ? this.currency : "USD");
        if (this.initialBalance == null) {
            this.initialBalance = ZERO_BALANCE;
        }
        if (this.nextTradeNumber < 1L) {
            throw new IllegalStateException("nextTradeNumber must be at least 1.");
        }
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.currency = normalizeCurrency(this.currency);
        if (this.nextTradeNumber < 1L) {
            throw new IllegalStateException("nextTradeNumber must be at least 1.");
        }
        this.updatedAt = Instant.now();
    }

    /**
     * Returns the current {@code nextTradeNumber} and advances the account counter by 1.
     * Callers must hold a pessimistic write lock on this account row within an active transaction.
     */
    public long allocateNextTradeNumber() {
        long allocated = this.nextTradeNumber;
        this.nextTradeNumber = Math.incrementExact(this.nextTradeNumber);
        return allocated;
    }

    public void archive() {
        this.archived = true;
    }

    public void unarchive() {
        this.archived = false;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getName() {
        return name;
    }

    public String getBroker() {
        return broker;
    }

    public TradingAccountType getAccountType() {
        return accountType;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getInitialBalance() {
        return initialBalance;
    }

    public long getNextTradeNumber() {
        return nextTradeNumber;
    }

    public boolean isArchived() {
        return archived;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
