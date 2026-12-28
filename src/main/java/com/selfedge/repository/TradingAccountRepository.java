package com.selfedge.repository;

import com.selfedge.entity.TradingAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradingAccountRepository extends JpaRepository<TradingAccount, UUID> {

    List<TradingAccount> findAllByUserIdOrderByArchivedAscCreatedAtAscIdAsc(UUID userId);

    List<TradingAccount> findAllByUserIdOrderByCreatedAtAscIdAsc(UUID userId);

    List<TradingAccount> findAllByUserIdAndArchivedFalseOrderByCreatedAtAscIdAsc(UUID userId);

    Optional<TradingAccount> findByIdAndUserId(UUID id, UUID userId);

    Optional<TradingAccount> findByIdAndUserIdAndArchivedFalse(UUID id, UUID userId);

    boolean existsByIdAndUserId(UUID id, UUID userId);
}
