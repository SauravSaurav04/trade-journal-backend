package com.selfedge.repository;

import com.selfedge.dto.trade.TradeSortDirection;
import com.selfedge.dto.trade.TradeSortField;
import com.selfedge.entity.Strategy;
import com.selfedge.entity.Trade;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Fetch;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class TradeRepositoryImpl implements TradeRepositoryCustom {

    private static final Pattern DIGITS_ONLY = Pattern.compile("^[0-9]+$");

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Page<Trade> findPageBySearchQuery(TradeSearchQuery query, Pageable pageable) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        // Count query without fetch joins
        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<Trade> countRoot = countQuery.from(Trade.class);
        countQuery.select(cb.count(countRoot));
        List<Predicate> countPredicates = buildPredicates(cb, countRoot, query);
        countQuery.where(countPredicates.toArray(Predicate[]::new));
        long totalElements = entityManager.createQuery(countQuery).getSingleResult();

        if (totalElements == 0L || pageable.getOffset() >= totalElements) {
            return new PageImpl<>(List.of(), pageable, totalElements);
        }

        // Data query with fetch joins to prevent N+1 under open-in-view: false
        CriteriaQuery<Trade> dataQuery = cb.createQuery(Trade.class);
        Root<Trade> dataRoot = dataQuery.from(Trade.class);
        dataRoot.fetch("account", JoinType.INNER);
        Fetch<Trade, Strategy> strategyFetch = dataRoot.fetch("strategy", JoinType.LEFT);

        List<Predicate> dataPredicates = buildPredicates(cb, dataRoot, query);
        dataQuery.where(dataPredicates.toArray(Predicate[]::new));
        dataQuery.orderBy(buildOrders(cb, dataRoot, strategyFetch, query.sortBy(), query.sortDir()));

        TypedQuery<Trade> typedQuery = entityManager.createQuery(dataQuery);
        typedQuery.setFirstResult(Math.toIntExact(pageable.getOffset()));
        typedQuery.setMaxResults(pageable.getPageSize());

        List<Trade> content = typedQuery.getResultList();
        return new PageImpl<>(content, pageable, totalElements);
    }

    @Override
    public List<Trade> findAllBySearchQuery(TradeSearchQuery query) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Trade> dataQuery = cb.createQuery(Trade.class);
        Root<Trade> dataRoot = dataQuery.from(Trade.class);
        dataRoot.fetch("account", JoinType.INNER);
        Fetch<Trade, Strategy> strategyFetch = dataRoot.fetch("strategy", JoinType.LEFT);

        List<Predicate> dataPredicates = buildPredicates(cb, dataRoot, query);
        dataQuery.where(dataPredicates.toArray(Predicate[]::new));
        dataQuery.orderBy(buildOrders(cb, dataRoot, strategyFetch, query.sortBy(), query.sortDir()));

        return entityManager.createQuery(dataQuery).getResultList();
    }

    private List<Predicate> buildPredicates(
            CriteriaBuilder cb,
            Root<Trade> root,
            TradeSearchQuery query
    ) {
        List<Predicate> predicates = new ArrayList<>();
        predicates.add(cb.equal(root.get("user").get("id"), query.userId()));
        predicates.add(cb.equal(root.get("account").get("id"), query.accountId()));

        if (query.from() != null && query.to() != null) {
            // CLOSED trades have non-null closedAt; OPEN trades have null closedAt.
            // COALESCE(closedAt, openedAt) enforces the exact rule: CLOSED -> closedAt, OPEN -> openedAt.
            Expression<Instant> tradeDateExpr = cb.coalesce(root.get("closedAt"), root.get("openedAt"));
            predicates.add(cb.greaterThanOrEqualTo(tradeDateExpr, query.from()));
            predicates.add(cb.lessThan(tradeDateExpr, query.to()));
        }

        if (query.search() != null && !query.search().isBlank()) {
            String trimmed = query.search().trim();
            String escapedPattern = "%" + escapeLikeWildcards(trimmed.toLowerCase(Locale.ROOT)) + "%";
            Predicate instrumentPredicate = cb.like(
                    cb.lower(root.get("instrument")),
                    escapedPattern,
                    '\\'
            );

            Long tradeNumberCandidate = parseTradeNumberCandidate(trimmed);
            if (tradeNumberCandidate != null) {
                predicates.add(cb.or(
                        instrumentPredicate,
                        cb.equal(root.get("tradeNumber"), tradeNumberCandidate)
                ));
            } else {
                predicates.add(instrumentPredicate);
            }
        }

        return predicates;
    }

    @SuppressWarnings("unchecked")
    private List<Order> buildOrders(
            CriteriaBuilder cb,
            Root<Trade> root,
            Fetch<Trade, Strategy> strategyFetch,
            TradeSortField sortBy,
            TradeSortDirection sortDir
    ) {
        List<Order> orders = new ArrayList<>();
        boolean isAsc = sortDir == TradeSortDirection.ASC;

        switch (sortBy) {
            case TRADE_NUMBER -> orders.add(isAsc ? cb.asc(root.get("tradeNumber")) : cb.desc(root.get("tradeNumber")));
            case INSTRUMENT -> orders.add(isAsc
                    ? cb.asc(cb.lower(root.get("instrument")))
                    : cb.desc(cb.lower(root.get("instrument"))));
            case TRADE_DATE -> {
                Expression<Instant> tradeDateExpr = cb.coalesce(root.get("closedAt"), root.get("openedAt"));
                orders.add(isAsc ? cb.asc(tradeDateExpr) : cb.desc(tradeDateExpr));
            }
            case SIDE -> orders.add(isAsc ? cb.asc(root.get("side")) : cb.desc(root.get("side")));
            case QUANTITY -> orders.add(isAsc ? cb.asc(root.get("quantity")) : cb.desc(root.get("quantity")));
            case FEES -> orders.add(isAsc ? cb.asc(root.get("fees")) : cb.desc(root.get("fees")));
            case SWAP_FEE -> orders.add(isAsc ? cb.asc(root.get("swapFee")) : cb.desc(root.get("swapFee")));
            case ENTRY_PRICE -> orders.add(isAsc ? cb.asc(root.get("entryPrice")) : cb.desc(root.get("entryPrice")));
            case EXIT_PRICE -> addNullableOrder(cb, orders, root.get("exitPrice"), sortDir);
            case PLANNED_RISK -> addNullableOrder(cb, orders, root.get("plannedRisk"), sortDir);
            case R_MULTIPLE -> addNullableOrder(cb, orders, root.get("rMultiple"), sortDir);
            case NET_PNL -> addNullableOrder(cb, orders, root.get("netPnl"), sortDir);
            case STATUS -> orders.add(isAsc ? cb.asc(root.get("status")) : cb.desc(root.get("status")));
            case ASSET_CLASS -> orders.add(isAsc ? cb.asc(root.get("assetClass")) : cb.desc(root.get("assetClass")));
            case STRATEGY -> {
                Join<Trade, Strategy> strategyJoin = (Join<Trade, Strategy>) strategyFetch;
                addNullableOrder(cb, orders, cb.lower(strategyJoin.get("name")), sortDir);
            }
            case GROSS_PNL -> addNullableOrder(cb, orders, root.get("grossPnl"), sortDir);
            case STOP_LOSS -> addNullableOrder(cb, orders, root.get("stopLoss"), sortDir);
            case TAKE_PROFIT -> addNullableOrder(cb, orders, root.get("takeProfit"), sortDir);
        }

        // Deterministic tie-breakers
        if (sortBy != TradeSortField.TRADE_NUMBER) {
            orders.add(cb.desc(root.get("tradeNumber")));
        }
        orders.add(cb.desc(root.get("id")));
        return orders;
    }

    private <T> void addNullableOrder(
            CriteriaBuilder cb,
            List<Order> orders,
            Expression<T> expr,
            TradeSortDirection sortDir
    ) {
        Expression<Integer> nullRank = cb.<Integer>selectCase()
                .when(cb.isNull(expr), 1)
                .otherwise(0);
        orders.add(cb.asc(nullRank));
        orders.add(sortDir == TradeSortDirection.ASC ? cb.asc(expr) : cb.desc(expr));
    }

    private static String escapeLikeWildcards(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static Long parseTradeNumberCandidate(String trimmedSearch) {
        String candidate = trimmedSearch.startsWith("#")
                ? trimmedSearch.substring(1).trim()
                : trimmedSearch;
        if (!DIGITS_ONLY.matcher(candidate).matches()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(candidate);
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
