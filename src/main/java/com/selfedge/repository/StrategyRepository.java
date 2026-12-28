package com.selfedge.repository;

import com.selfedge.entity.Strategy;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StrategyRepository extends JpaRepository<Strategy, UUID> {

    List<Strategy> findAllByUserIdOrderByNameAsc(UUID userId);

    List<Strategy> findAllByUserIdAndArchivedFalseOrderByNameAsc(UUID userId);

    Optional<Strategy> findByIdAndUserId(UUID id, UUID userId);

    Optional<Strategy> findByIdAndUserIdAndArchivedFalse(UUID id, UUID userId);

    boolean existsByIdAndUserId(UUID id, UUID userId);

    boolean existsByUserIdAndName(UUID userId, String name);
}
