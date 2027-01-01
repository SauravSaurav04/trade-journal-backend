package com.selfedge.repository;

import com.selfedge.entity.Trade;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

public interface TradeRepositoryCustom {

    Page<Trade> findPageBySearchQuery(TradeSearchQuery query, Pageable pageable);

    List<Trade> findAllBySearchQuery(TradeSearchQuery query);
}
