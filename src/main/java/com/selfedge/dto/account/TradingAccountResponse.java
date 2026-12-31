package com.selfedge.dto.account;

import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.TradingAccountType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

public record TradingAccountResponse(
        UUID id,
        String name,
        String broker,
        TradingAccountType accountType,
        String currency,
        String initialBalance,
        boolean archived,
        Instant createdAt,
        Instant updatedAt
) {
    private static final int MONEY_SCALE = 4;

    public static TradingAccountResponse from(TradingAccount account) {
        return new TradingAccountResponse(
                account.getId(),
                account.getName(),
                account.getBroker(),
                account.getAccountType(),
                account.getCurrency(),
                formatBalance(account.getInitialBalance()),
                account.isArchived(),
                account.getCreatedAt(),
                account.getUpdatedAt()
        );
    }

    private static String formatBalance(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}
