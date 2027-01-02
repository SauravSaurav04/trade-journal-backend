package com.selfedge.repository;

import com.selfedge.entity.TradingAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TradingAccountRepository extends JpaRepository<TradingAccount, UUID> {

    List<TradingAccount> findAllByUserIdOrderByArchivedAscCreatedAtAscIdAsc(UUID userId);

    List<TradingAccount> findAllByUserIdOrderByCreatedAtAscIdAsc(UUID userId);

    List<TradingAccount> findAllByUserIdAndArchivedFalseOrderByCreatedAtAscIdAsc(UUID userId);

    Optional<TradingAccount> findByIdAndUserId(UUID id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM TradingAccount a WHERE a.id = :id AND a.user.id = :userId")
    Optional<TradingAccount> findByIdAndUserIdForUpdate(
            @Param("id") UUID id,
            @Param("userId") UUID userId
    );

    Optional<TradingAccount> findByIdAndUserIdAndArchivedFalse(UUID id, UUID userId);

    boolean existsByIdAndUserId(UUID id, UUID userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM TradingAccount a WHERE a.id = :id AND a.user.id = :userId")
    int deleteByIdAndUserId(@Param("id") UUID id, @Param("userId") UUID userId);
}
