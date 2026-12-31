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
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Domain entity representing a single trading journal entry.
 *
 * <p>Known simplification limitations:
 * <ul>
 *   <li>No {@code contract_multiplier} is stored; realized gross P&amp;L is computed strictly from
 *       raw price difference multiplied by the entered {@code quantity}. No universal lot-size or
 *       contract-sizing convention is assumed for Forex, Options, Futures, CFDs, Commodities, or Indices.</li>
 *   <li>Currency conversion is out of scope; {@link TradingAccount#getCurrency()} is treated as the
 *       intended P&amp;L display currency without converting cross-currency instrument P&amp;L.</li>
 * </ul>
 */
@Entity
@Table(
        name = "trades",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_trades_account_trade_number",
                columnNames = {"account_id", "trade_number"}
        )
)
public class Trade {

    private static final int PRICE_QUANTITY_SCALE = 8;
    private static final int MONEY_SCALE = 4;
    private static final int R_MULTIPLE_SCALE = 4;
    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(MONEY_SCALE);
    private static final BigDecimal MAX_PRICE_QUANTITY_ABS = new BigDecimal("99999999999.99999999");
    private static final BigDecimal MAX_MONEY_ABS = new BigDecimal("999999999999999.9999");
    private static final BigDecimal MAX_R_MULTIPLE_ABS = new BigDecimal("999999.9999");
    private static final int MAX_INSTRUMENT_LENGTH = 32;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private TradingAccount account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "strategy_id")
    private Strategy strategy;

    @Column(name = "trade_number", nullable = false, updatable = false)
    private Long tradeNumber;

    @Column(name = "instrument", nullable = false, length = 32)
    private String instrument;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_class", nullable = false, length = 32)
    private AssetClass assetClass;

    @Enumerated(EnumType.STRING)
    @Column(name = "side", nullable = false, length = 16)
    private TradeSide side;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private TradeStatus status;

    @Column(name = "entry_price", nullable = false, precision = 19, scale = 8)
    private BigDecimal entryPrice;

    @Column(name = "exit_price", precision = 19, scale = 8)
    private BigDecimal exitPrice;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 8)
    private BigDecimal quantity;

    @Column(name = "stop_loss", precision = 19, scale = 8)
    private BigDecimal stopLoss;

    @Column(name = "take_profit", precision = 19, scale = 8)
    private BigDecimal takeProfit;

    @Column(name = "fees", nullable = false, precision = 19, scale = 4)
    private BigDecimal fees = ZERO_AMOUNT;

    /**
     * Overnight financing / swap adjustment in account currency.
     * Positive values represent a charge; negative values represent a credit.
     */
    @Column(name = "swap_fee", nullable = false, precision = 19, scale = 4)
    private BigDecimal swapFee = ZERO_AMOUNT;

    @Column(name = "gross_pnl", precision = 19, scale = 4)
    private BigDecimal grossPnl;

    @Column(name = "net_pnl", precision = 19, scale = 4)
    private BigDecimal netPnl;

    @Column(name = "planned_risk", precision = 19, scale = 4)
    private BigDecimal plannedRisk;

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
            Long tradeNumber,
            String instrument,
            AssetClass assetClass,
            TradeSide side,
            BigDecimal entryPrice,
            BigDecimal quantity,
            BigDecimal stopLoss,
            BigDecimal takeProfit,
            BigDecimal fees,
            BigDecimal swapFee,
            BigDecimal plannedRisk,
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
        if (tradeNumber == null || tradeNumber <= 0) {
            throw new IllegalArgumentException("tradeNumber must be greater than zero.");
        }
        String trimmedInstrument = normalizeRequiredInstrument(instrument);
        if (assetClass == null) {
            throw new IllegalArgumentException("assetClass must not be null.");
        }
        if (side == null) {
            throw new IllegalArgumentException("side must not be null.");
        }
        BigDecimal normalizedEntryPrice = normalizeScale(entryPrice, PRICE_QUANTITY_SCALE);
        requirePositive(normalizedEntryPrice, "entryPrice");
        BigDecimal normalizedQuantity = normalizeScale(quantity, PRICE_QUANTITY_SCALE);
        requirePositive(normalizedQuantity, "quantity");
        BigDecimal normalizedStopLoss = normalizeScale(stopLoss, PRICE_QUANTITY_SCALE);
        if (normalizedStopLoss != null) {
            requirePositive(normalizedStopLoss, "stopLoss");
        }
        BigDecimal normalizedTakeProfit = normalizeScale(takeProfit, PRICE_QUANTITY_SCALE);
        if (normalizedTakeProfit != null) {
            requirePositive(normalizedTakeProfit, "takeProfit");
        }
        BigDecimal resolvedFees = fees != null ? normalizeScale(fees, MONEY_SCALE) : ZERO_AMOUNT;
        if (resolvedFees.signum() < 0) {
            throw new IllegalArgumentException("fees must not be negative.");
        }
        BigDecimal resolvedSwapFee = swapFee != null ? normalizeScale(swapFee, MONEY_SCALE) : ZERO_AMOUNT;
        BigDecimal normalizedPlannedRisk = normalizeScale(plannedRisk, MONEY_SCALE);
        if (normalizedPlannedRisk != null && normalizedPlannedRisk.signum() < 0) {
            throw new IllegalArgumentException("plannedRisk must not be negative.");
        }
        if (openedAt == null) {
            throw new IllegalArgumentException("openedAt must not be null.");
        }

        this.user = user;
        this.account = account;
        this.strategy = strategy;
        this.tradeNumber = tradeNumber;
        this.instrument = trimmedInstrument;
        this.assetClass = assetClass;
        this.side = side;
        this.status = TradeStatus.OPEN;
        this.entryPrice = normalizedEntryPrice;
        this.quantity = normalizedQuantity;
        this.stopLoss = normalizedStopLoss;
        this.takeProfit = normalizedTakeProfit;
        this.fees = resolvedFees;
        this.swapFee = resolvedSwapFee;
        this.plannedRisk = normalizedPlannedRisk;
        this.rMultiple = null;
        this.openedAt = openedAt;
        this.notes = notes;
    }

    private static String normalizeRequiredInstrument(String instrument) {
        if (instrument == null || instrument.isBlank()) {
            throw new IllegalArgumentException("instrument must not be blank.");
        }
        String trimmed = instrument.trim();
        if (trimmed.length() > MAX_INSTRUMENT_LENGTH) {
            throw new IllegalArgumentException("instrument must not exceed " + MAX_INSTRUMENT_LENGTH + " characters.");
        }
        return trimmed;
    }

    private static BigDecimal normalizeScale(BigDecimal value, int scale) {
        return value != null ? value.setScale(scale, RoundingMode.HALF_UP) : null;
    }

    private static void requirePositive(BigDecimal value, String fieldName) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(fieldName + " must be greater than zero.");
        }
    }

    private static void requireWithinRange(BigDecimal value, BigDecimal maxAbs, String fieldName, String columnType) {
        if (value.abs().compareTo(maxAbs) > 0) {
            throw new IllegalArgumentException(
                    "Calculated " + fieldName + " exceeds supported " + columnType + " precision."
            );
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
        if (this.fees == null) {
            this.fees = ZERO_AMOUNT;
        }
        if (this.swapFee == null) {
            this.swapFee = ZERO_AMOUNT;
        }
        if (this.status == TradeStatus.OPEN) {
            this.exitPrice = null;
            this.closedAt = null;
            this.grossPnl = null;
            this.netPnl = null;
            this.rMultiple = null;
        }
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        if (this.status == TradeStatus.OPEN
                && (this.exitPrice != null
                || this.closedAt != null
                || this.grossPnl != null
                || this.netPnl != null
                || this.rMultiple != null)) {
            throw new IllegalStateException("OPEN trades must not have realized closing fields set.");
        }
        this.updatedAt = Instant.now();
    }

    /**
     * Closes this trade and calculates realized {@code grossPnl}, {@code netPnl}, and
     * {@code rMultiple} using {@link BigDecimal} arithmetic with {@link RoundingMode#HALF_UP}.
     *
     * <p>Formulas:
     * <ul>
     *   <li>{@code BUY}: {@code (exitPrice - entryPrice) * quantity}</li>
     *   <li>{@code SELL}: {@code (entryPrice - exitPrice) * quantity}</li>
     *   <li>{@code netPnl = grossPnl - fees - swapFee} (positive {@code swapFee} is a charge;
     *       negative {@code swapFee} is a credit)</li>
     *   <li>{@code rMultiple = netPnl / plannedRisk} when {@code plannedRisk > 0}, otherwise {@code null}</li>
     * </ul>
     *
     * <p>Known limitation: without {@code contract_multiplier} or FX conversion rates, calculations
     * operate on raw price difference times entered {@code quantity} in the account's display currency.
     */
    public void close(BigDecimal exitPrice, Instant closedAt) {
        if (this.status == TradeStatus.CLOSED) {
            throw new IllegalStateException("Trade is already closed.");
        }
        BigDecimal normalizedExitPrice = normalizeScale(exitPrice, PRICE_QUANTITY_SCALE);
        requirePositive(normalizedExitPrice, "exitPrice");
        requireWithinRange(normalizedExitPrice, MAX_PRICE_QUANTITY_ABS, "exitPrice", "NUMERIC(19,8)");
        if (closedAt == null) {
            throw new IllegalArgumentException("closedAt must not be null.");
        }
        if (closedAt.isBefore(this.openedAt)) {
            throw new IllegalArgumentException("closedAt must not be earlier than openedAt.");
        }

        RealizedMetrics metrics = calculateRealizedMetrics(
                this.side,
                this.entryPrice,
                normalizedExitPrice,
                this.quantity,
                this.fees,
                this.swapFee,
                this.plannedRisk
        );

        this.status = TradeStatus.CLOSED;
        this.exitPrice = normalizedExitPrice;
        this.closedAt = closedAt;
        this.grossPnl = metrics.grossPnl();
        this.netPnl = metrics.netPnl();
        this.rMultiple = metrics.rMultiple();
    }

    /**
     * Updates editable fields of this trade while preserving database constraints, immutable
     * identity fields ({@code id}, {@code user}, {@code tradeNumber}), and the strict one-way
     * lifecycle ({@code OPEN -> CLOSED}).
     *
     * <p>Manual P&amp;L / R Multiple semantics for {@code CLOSED} trades:
     * <ul>
     *   <li>If {@code status} is already {@code CLOSED}, omitted realized metrics preserve their
     *       existing persisted values (never silently overwritten).</li>
     *   <li>If transitioning {@code OPEN -> CLOSED}, omitted realized metrics are initialized using
     *       {@link #calculateRealizedMetrics}.</li>
     *   <li>Explicitly supplied {@code grossPnl}, {@code netPnl}, or {@code rMultiple} values are
     *       validated and persisted verbatim.</li>
     * </ul>
     */
    public void updateDetails(
            String instrument,
            AssetClass assetClass,
            TradeSide side,
            TradeStatus targetStatus,
            BigDecimal entryPrice,
            BigDecimal exitPrice,
            BigDecimal quantity,
            BigDecimal stopLoss,
            BigDecimal takeProfit,
            BigDecimal fees,
            BigDecimal swapFee,
            BigDecimal plannedRisk,
            Instant openedAt,
            Instant closedAt,
            String notes,
            boolean grossPnlSpecified,
            BigDecimal requestedGrossPnl,
            boolean netPnlSpecified,
            BigDecimal requestedNetPnl,
            boolean rMultipleSpecified,
            BigDecimal requestedRMultiple
    ) {
        if (targetStatus == null) {
            throw new IllegalArgumentException("status must not be null.");
        }
        if (this.status == TradeStatus.CLOSED && targetStatus == TradeStatus.OPEN) {
            throw new IllegalStateException("Closed trades cannot be reopened.");
        }
        String trimmedInstrument = normalizeRequiredInstrument(instrument);
        if (assetClass == null) {
            throw new IllegalArgumentException("assetClass must not be null.");
        }
        if (side == null) {
            throw new IllegalArgumentException("side must not be null.");
        }

        BigDecimal normalizedEntryPrice = normalizeScale(entryPrice, PRICE_QUANTITY_SCALE);
        requirePositive(normalizedEntryPrice, "entryPrice");
        requireWithinRange(normalizedEntryPrice, MAX_PRICE_QUANTITY_ABS, "entryPrice", "NUMERIC(19,8)");

        BigDecimal normalizedQuantity = normalizeScale(quantity, PRICE_QUANTITY_SCALE);
        requirePositive(normalizedQuantity, "quantity");
        requireWithinRange(normalizedQuantity, MAX_PRICE_QUANTITY_ABS, "quantity", "NUMERIC(19,8)");

        BigDecimal normalizedStopLoss = normalizeScale(stopLoss, PRICE_QUANTITY_SCALE);
        if (normalizedStopLoss != null) {
            requirePositive(normalizedStopLoss, "stopLoss");
            requireWithinRange(normalizedStopLoss, MAX_PRICE_QUANTITY_ABS, "stopLoss", "NUMERIC(19,8)");
        }

        BigDecimal normalizedTakeProfit = normalizeScale(takeProfit, PRICE_QUANTITY_SCALE);
        if (normalizedTakeProfit != null) {
            requirePositive(normalizedTakeProfit, "takeProfit");
            requireWithinRange(normalizedTakeProfit, MAX_PRICE_QUANTITY_ABS, "takeProfit", "NUMERIC(19,8)");
        }

        BigDecimal normalizedFees = normalizeScale(fees, MONEY_SCALE);
        if (normalizedFees == null || normalizedFees.signum() < 0) {
            throw new IllegalArgumentException("fees must not be negative.");
        }
        requireWithinRange(normalizedFees, MAX_MONEY_ABS, "fees", "NUMERIC(19,4)");

        BigDecimal normalizedSwapFee = normalizeScale(swapFee, MONEY_SCALE);
        if (normalizedSwapFee == null) {
            throw new IllegalArgumentException("swapFee must not be null.");
        }
        requireWithinRange(normalizedSwapFee, MAX_MONEY_ABS, "swapFee", "NUMERIC(19,4)");

        BigDecimal normalizedPlannedRisk = normalizeScale(plannedRisk, MONEY_SCALE);
        if (normalizedPlannedRisk != null) {
            if (normalizedPlannedRisk.signum() < 0) {
                throw new IllegalArgumentException("plannedRisk must not be negative.");
            }
            requireWithinRange(normalizedPlannedRisk, MAX_MONEY_ABS, "plannedRisk", "NUMERIC(19,4)");
        }

        if (openedAt == null) {
            throw new IllegalArgumentException("openedAt must not be null.");
        }

        if (targetStatus == TradeStatus.OPEN) {
            if (exitPrice != null) {
                throw new IllegalArgumentException("exitPrice must be null for OPEN trades.");
            }
            if (closedAt != null) {
                throw new IllegalArgumentException("closedAt must be null for OPEN trades.");
            }
            if (grossPnlSpecified && requestedGrossPnl != null) {
                throw new IllegalArgumentException("grossPnl must be null for OPEN trades.");
            }
            if (netPnlSpecified && requestedNetPnl != null) {
                throw new IllegalArgumentException("netPnl must be null for OPEN trades.");
            }
            if (rMultipleSpecified && requestedRMultiple != null) {
                throw new IllegalArgumentException("rMultiple must be null for OPEN trades.");
            }
            this.instrument = trimmedInstrument;
            this.assetClass = assetClass;
            this.side = side;
            this.status = TradeStatus.OPEN;
            this.entryPrice = normalizedEntryPrice;
            this.exitPrice = null;
            this.quantity = normalizedQuantity;
            this.stopLoss = normalizedStopLoss;
            this.takeProfit = normalizedTakeProfit;
            this.fees = normalizedFees;
            this.swapFee = normalizedSwapFee;
            this.plannedRisk = normalizedPlannedRisk;
            this.grossPnl = null;
            this.netPnl = null;
            this.rMultiple = null;
            this.openedAt = openedAt;
            this.closedAt = null;
            this.notes = notes;
            return;
        }

        BigDecimal normalizedExitPrice = normalizeScale(exitPrice, PRICE_QUANTITY_SCALE);
        requirePositive(normalizedExitPrice, "exitPrice");
        requireWithinRange(normalizedExitPrice, MAX_PRICE_QUANTITY_ABS, "exitPrice", "NUMERIC(19,8)");
        if (closedAt == null) {
            throw new IllegalArgumentException("closedAt is required when status is CLOSED.");
        }
        if (closedAt.isBefore(openedAt)) {
            throw new IllegalArgumentException("closedAt must not be earlier than openedAt.");
        }

        boolean wasOpen = this.status == TradeStatus.OPEN;
        RealizedMetrics defaultMetrics = wasOpen
                && (!grossPnlSpecified || !netPnlSpecified || !rMultipleSpecified)
                ? calculateRealizedMetrics(
                        side,
                        normalizedEntryPrice,
                        normalizedExitPrice,
                        normalizedQuantity,
                        normalizedFees,
                        normalizedSwapFee,
                        normalizedPlannedRisk
                )
                : null;

        BigDecimal nextGrossPnl;
        if (grossPnlSpecified) {
            if (requestedGrossPnl == null) {
                throw new IllegalArgumentException("grossPnl must not be null for CLOSED trades.");
            }
            requireMaxScale(requestedGrossPnl, MONEY_SCALE, "grossPnl");
            nextGrossPnl = normalizeScale(requestedGrossPnl, MONEY_SCALE);
            requireWithinRange(nextGrossPnl, MAX_MONEY_ABS, "grossPnl", "NUMERIC(19,4)");
        } else if (wasOpen) {
            nextGrossPnl = defaultMetrics.grossPnl();
        } else {
            nextGrossPnl = this.grossPnl;
        }

        BigDecimal nextNetPnl;
        if (netPnlSpecified) {
            if (requestedNetPnl == null) {
                throw new IllegalArgumentException("netPnl must not be null for CLOSED trades.");
            }
            requireMaxScale(requestedNetPnl, MONEY_SCALE, "netPnl");
            nextNetPnl = normalizeScale(requestedNetPnl, MONEY_SCALE);
            requireWithinRange(nextNetPnl, MAX_MONEY_ABS, "netPnl", "NUMERIC(19,4)");
        } else if (wasOpen) {
            nextNetPnl = defaultMetrics.netPnl();
        } else {
            nextNetPnl = this.netPnl;
        }

        BigDecimal nextRMultiple;
        if (rMultipleSpecified) {
            if (requestedRMultiple == null) {
                nextRMultiple = null;
            } else {
                requireMaxScale(requestedRMultiple, R_MULTIPLE_SCALE, "rMultiple");
                nextRMultiple = normalizeScale(requestedRMultiple, R_MULTIPLE_SCALE);
                requireWithinRange(nextRMultiple, MAX_R_MULTIPLE_ABS, "rMultiple", "NUMERIC(10,4)");
            }
        } else if (wasOpen) {
            nextRMultiple = defaultMetrics.rMultiple();
        } else {
            nextRMultiple = this.rMultiple;
        }

        this.instrument = trimmedInstrument;
        this.assetClass = assetClass;
        this.side = side;
        this.status = TradeStatus.CLOSED;
        this.entryPrice = normalizedEntryPrice;
        this.exitPrice = normalizedExitPrice;
        this.quantity = normalizedQuantity;
        this.stopLoss = normalizedStopLoss;
        this.takeProfit = normalizedTakeProfit;
        this.fees = normalizedFees;
        this.swapFee = normalizedSwapFee;
        this.plannedRisk = normalizedPlannedRisk;
        this.grossPnl = nextGrossPnl;
        this.netPnl = nextNetPnl;
        this.rMultiple = nextRMultiple;
        this.openedAt = openedAt;
        this.closedAt = closedAt;
        this.notes = notes;
    }

    private static void requireMaxScale(BigDecimal value, int maxScale, String fieldName) {
        if (value.stripTrailingZeros().scale() > maxScale) {
            throw new IllegalArgumentException(
                    fieldName + " must have at most " + maxScale + " decimal places."
            );
        }
    }

    /**
     * Moves this trade to another active trading account owned by the same user with the exact
     * same currency, without modifying {@code tradeNumber}.
     */
    public void transferAccount(TradingAccount targetAccount) {
        if (targetAccount == null) {
            throw new IllegalArgumentException("accountId must not be null.");
        }
        validateOwnership(this.user, targetAccount.getUser(), "Trading account");
        if (targetAccount.isArchived()) {
            throw new IllegalStateException("Cannot move a trade to an archived trading account.");
        }
        if (!this.account.getCurrency().equals(targetAccount.getCurrency())) {
            throw new IllegalStateException(
                    "Cross-currency account transfers are not allowed ("
                            + this.account.getCurrency()
                            + " to "
                            + targetAccount.getCurrency()
                            + ")."
            );
        }
        this.account = targetAccount;
    }

    private static RealizedMetrics calculateRealizedMetrics(
            TradeSide side,
            BigDecimal entryPrice,
            BigDecimal exitPrice,
            BigDecimal quantity,
            BigDecimal fees,
            BigDecimal swapFee,
            BigDecimal plannedRisk
    ) {
        BigDecimal effectiveEntryPrice = normalizeScale(entryPrice, PRICE_QUANTITY_SCALE);
        BigDecimal effectiveExitPrice = normalizeScale(exitPrice, PRICE_QUANTITY_SCALE);
        BigDecimal effectiveQuantity = normalizeScale(quantity, PRICE_QUANTITY_SCALE);
        BigDecimal priceDiff = side == TradeSide.BUY
                ? effectiveExitPrice.subtract(effectiveEntryPrice)
                : effectiveEntryPrice.subtract(effectiveExitPrice);

        BigDecimal calculatedGrossPnl = priceDiff
                .multiply(effectiveQuantity)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        requireWithinRange(calculatedGrossPnl, MAX_MONEY_ABS, "grossPnl", "NUMERIC(19,4)");

        BigDecimal effectiveFees = fees != null ? normalizeScale(fees, MONEY_SCALE) : ZERO_AMOUNT;
        BigDecimal effectiveSwapFee = swapFee != null ? normalizeScale(swapFee, MONEY_SCALE) : ZERO_AMOUNT;
        BigDecimal effectivePlannedRisk = normalizeScale(plannedRisk, MONEY_SCALE);

        BigDecimal calculatedNetPnl = calculatedGrossPnl
                .subtract(effectiveFees)
                .subtract(effectiveSwapFee)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        requireWithinRange(calculatedNetPnl, MAX_MONEY_ABS, "netPnl", "NUMERIC(19,4)");

        BigDecimal calculatedRMultiple = null;
        if (effectivePlannedRisk != null && effectivePlannedRisk.signum() > 0) {
            calculatedRMultiple = calculatedNetPnl.divide(
                    effectivePlannedRisk,
                    R_MULTIPLE_SCALE,
                    RoundingMode.HALF_UP
            );
            requireWithinRange(calculatedRMultiple, MAX_R_MULTIPLE_ABS, "rMultiple", "NUMERIC(10,4)");
        }

        return new RealizedMetrics(calculatedGrossPnl, calculatedNetPnl, calculatedRMultiple);
    }

    private record RealizedMetrics(BigDecimal grossPnl, BigDecimal netPnl, BigDecimal rMultiple) {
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

    public Long getTradeNumber() {
        return tradeNumber;
    }

    public String getInstrument() {
        return instrument;
    }

    public AssetClass getAssetClass() {
        return assetClass;
    }

    public TradeSide getSide() {
        return side;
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

    public BigDecimal getStopLoss() {
        return stopLoss;
    }

    public BigDecimal getTakeProfit() {
        return takeProfit;
    }

    public BigDecimal getFees() {
        return fees;
    }

    public BigDecimal getSwapFee() {
        return swapFee;
    }

    public BigDecimal getGrossPnl() {
        return grossPnl;
    }

    public BigDecimal getNetPnl() {
        return netPnl;
    }

    public BigDecimal getPlannedRisk() {
        return plannedRisk;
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
