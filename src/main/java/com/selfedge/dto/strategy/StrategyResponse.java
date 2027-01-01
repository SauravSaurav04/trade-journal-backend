package com.selfedge.dto.strategy;

import com.selfedge.entity.Strategy;

import java.time.Instant;
import java.util.UUID;

public record StrategyResponse(
        UUID id,
        String name,
        String description,
        boolean archived,
        Instant createdAt,
        Instant updatedAt
) {
    public static StrategyResponse from(Strategy strategy) {
        return new StrategyResponse(
                strategy.getId(),
                strategy.getName(),
                strategy.getDescription(),
                strategy.isArchived(),
                strategy.getCreatedAt(),
                strategy.getUpdatedAt()
        );
    }
}
