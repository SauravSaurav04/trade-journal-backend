package com.selfedge.dto.account;

import com.selfedge.entity.TradingAccountType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Creation payload for {@code POST /api/v1/trading-accounts}.
 *
 * <p>The owning {@code userId} is always derived from the authenticated security context.
 * {@code initialBalance} must fit within PostgreSQL {@code NUMERIC(19,4)} without rounding
 * (at most 15 integer digits and 4 fractional digits). Newly created accounts only accept
 * {@code USD} or {@code INR}.
 */
public record CreateTradingAccountRequest(
        @NotBlank(message = "name is required.")
        @Size(max = 100, message = "name must not exceed 100 characters.")
        String name,

        @Size(max = 100, message = "broker must not exceed 100 characters.")
        String broker,

        @NotNull(message = "accountType is required.")
        TradingAccountType accountType,

        @NotNull(message = "initialBalance is required.")
        @DecimalMin(value = "0.0", message = "initialBalance must not be negative.")
        @Digits(integer = 15, fraction = 4, message = "initialBalance must have at most 15 integer digits and 4 decimal places.")
        BigDecimal initialBalance,

        @NotBlank(message = "currency is required.")
        @Pattern(regexp = "^(USD|INR)$", message = "currency must be either USD or INR.")
        String currency
) {
    public CreateTradingAccountRequest {
        if (name != null) {
            name = name.trim();
        }
        if (broker != null) {
            String trimmedBroker = broker.trim();
            broker = trimmedBroker.isEmpty() ? null : trimmedBroker;
        }
        if (currency != null) {
            currency = currency.trim().toUpperCase(Locale.ROOT);
        }
    }
}
