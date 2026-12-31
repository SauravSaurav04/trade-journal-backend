package com.selfedge.service;

import com.selfedge.dto.strategy.StrategyListResponse;
import com.selfedge.dto.strategy.StrategyResponse;
import com.selfedge.repository.StrategyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class StrategyService {

    private final StrategyRepository strategyRepository;

    public StrategyService(StrategyRepository strategyRepository) {
        this.strategyRepository = strategyRepository;
    }

    @Transactional(readOnly = true)
    public StrategyListResponse listStrategies(UUID userId) {
        List<StrategyResponse> strategies = strategyRepository
                .findAllByUserIdOrderByNameAsc(userId)
                .stream()
                .map(StrategyResponse::from)
                .toList();
        return new StrategyListResponse(strategies);
    }
}
