package com.selfedge.dto.trade;

import com.selfedge.entity.AssetClass;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradeStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Partial-update payload for {@code PATCH /api/v1/trades/{tradeId}}.
 *
 * <p>Uses explicit presence flags so omitted fields preserve their existing database values
 * while explicitly supplied {@code null} values clear nullable fields ({@code exitPrice},
 * {@code stopLoss}, {@code takeProfit}, {@code plannedRisk}, {@code closedAt}, {@code notes}).
 * Immutable fields ({@code tradeNumber}, {@code accountId}, {@code userId}) and out-of-scope
 * fields ({@code strategyId}) are intentionally omitted.
 */
public class TradeUpdateRequest {

    @Size(max = 32, message = "instrument must not exceed 32 characters.")
    private String instrument;
    private boolean instrumentSpecified;

    private AssetClass assetClass;
    private boolean assetClassSpecified;

    private TradeSide side;
    private boolean sideSpecified;

    private TradeStatus status;
    private boolean statusSpecified;

    @Positive(message = "entryPrice must be greater than zero.")
    private BigDecimal entryPrice;
    private boolean entryPriceSpecified;

    @Positive(message = "exitPrice must be greater than zero.")
    private BigDecimal exitPrice;
    private boolean exitPriceSpecified;

    @Positive(message = "quantity must be greater than zero.")
    private BigDecimal quantity;
    private boolean quantitySpecified;

    @Positive(message = "stopLoss must be greater than zero.")
    private BigDecimal stopLoss;
    private boolean stopLossSpecified;

    @Positive(message = "takeProfit must be greater than zero.")
    private BigDecimal takeProfit;
    private boolean takeProfitSpecified;

    @DecimalMin(value = "0.0", message = "fees must not be negative.")
    private BigDecimal fees;
    private boolean feesSpecified;

    private BigDecimal swapFee;
    private boolean swapFeeSpecified;

    @DecimalMin(value = "0.0", message = "plannedRisk must not be negative.")
    private BigDecimal plannedRisk;
    private boolean plannedRiskSpecified;

    private Instant openedAt;
    private boolean openedAtSpecified;

    private Instant closedAt;
    private boolean closedAtSpecified;

    @Size(max = 10000, message = "notes must not exceed 10000 characters.")
    private String notes;
    private boolean notesSpecified;

    public String getInstrument() {
        return instrument;
    }

    public void setInstrument(String instrument) {
        this.instrument = instrument;
        this.instrumentSpecified = true;
    }

    public boolean isInstrumentSpecified() {
        return instrumentSpecified;
    }

    public AssetClass getAssetClass() {
        return assetClass;
    }

    public void setAssetClass(AssetClass assetClass) {
        this.assetClass = assetClass;
        this.assetClassSpecified = true;
    }

    public boolean isAssetClassSpecified() {
        return assetClassSpecified;
    }

    public TradeSide getSide() {
        return side;
    }

    public void setSide(TradeSide side) {
        this.side = side;
        this.sideSpecified = true;
    }

    public boolean isSideSpecified() {
        return sideSpecified;
    }

    public TradeStatus getStatus() {
        return status;
    }

    public void setStatus(TradeStatus status) {
        this.status = status;
        this.statusSpecified = true;
    }

    public boolean isStatusSpecified() {
        return statusSpecified;
    }

    public BigDecimal getEntryPrice() {
        return entryPrice;
    }

    public void setEntryPrice(BigDecimal entryPrice) {
        this.entryPrice = entryPrice;
        this.entryPriceSpecified = true;
    }

    public boolean isEntryPriceSpecified() {
        return entryPriceSpecified;
    }

    public BigDecimal getExitPrice() {
        return exitPrice;
    }

    public void setExitPrice(BigDecimal exitPrice) {
        this.exitPrice = exitPrice;
        this.exitPriceSpecified = true;
    }

    public boolean isExitPriceSpecified() {
        return exitPriceSpecified;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public void setQuantity(BigDecimal quantity) {
        this.quantity = quantity;
        this.quantitySpecified = true;
    }

    public boolean isQuantitySpecified() {
        return quantitySpecified;
    }

    public BigDecimal getStopLoss() {
        return stopLoss;
    }

    public void setStopLoss(BigDecimal stopLoss) {
        this.stopLoss = stopLoss;
        this.stopLossSpecified = true;
    }

    public boolean isStopLossSpecified() {
        return stopLossSpecified;
    }

    public BigDecimal getTakeProfit() {
        return takeProfit;
    }

    public void setTakeProfit(BigDecimal takeProfit) {
        this.takeProfit = takeProfit;
        this.takeProfitSpecified = true;
    }

    public boolean isTakeProfitSpecified() {
        return takeProfitSpecified;
    }

    public BigDecimal getFees() {
        return fees;
    }

    public void setFees(BigDecimal fees) {
        this.fees = fees;
        this.feesSpecified = true;
    }

    public boolean isFeesSpecified() {
        return feesSpecified;
    }

    public BigDecimal getSwapFee() {
        return swapFee;
    }

    public void setSwapFee(BigDecimal swapFee) {
        this.swapFee = swapFee;
        this.swapFeeSpecified = true;
    }

    public boolean isSwapFeeSpecified() {
        return swapFeeSpecified;
    }

    public BigDecimal getPlannedRisk() {
        return plannedRisk;
    }

    public void setPlannedRisk(BigDecimal plannedRisk) {
        this.plannedRisk = plannedRisk;
        this.plannedRiskSpecified = true;
    }

    public boolean isPlannedRiskSpecified() {
        return plannedRiskSpecified;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public void setOpenedAt(Instant openedAt) {
        this.openedAt = openedAt;
        this.openedAtSpecified = true;
    }

    public boolean isOpenedAtSpecified() {
        return openedAtSpecified;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public void setClosedAt(Instant closedAt) {
        this.closedAt = closedAt;
        this.closedAtSpecified = true;
    }

    public boolean isClosedAtSpecified() {
        return closedAtSpecified;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
        this.notesSpecified = true;
    }

    public boolean isNotesSpecified() {
        return notesSpecified;
    }
}
