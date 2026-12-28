package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.exception.InvalidRequestParameterException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

@Component
public class DashboardDateRangeResolver {

    private static final String DEFAULT_TIMEZONE = "UTC";

    private final Clock clock;

    public DashboardDateRangeResolver() {
        this(Clock.systemUTC());
    }

    DashboardDateRangeResolver(Clock clock) {
        this.clock = clock;
    }

    public ResolvedDashboardPeriod resolve(
            DashboardDateRange dateRange,
            String timezone,
            LocalDate fromDate,
            LocalDate toDate
    ) {
        DashboardDateRange effectiveRange = dateRange != null ? dateRange : DashboardDateRange.TODAY;
        ZoneId zoneId = resolveZoneId(timezone);

        if (effectiveRange == DashboardDateRange.CUSTOM) {
            if (fromDate == null || toDate == null) {
                throw new InvalidRequestParameterException(
                        "fromDate and toDate are required when dateRange is CUSTOM."
                );
            }
            if (fromDate.isAfter(toDate)) {
                throw new InvalidRequestParameterException("fromDate must not be after toDate.");
            }
            Instant from = fromDate.atStartOfDay(zoneId).toInstant();
            Instant to = toDate.plusDays(1).atStartOfDay(zoneId).toInstant();
            return new ResolvedDashboardPeriod(effectiveRange, zoneId.getId(), from, to);
        }

        if (fromDate != null || toDate != null) {
            throw new InvalidRequestParameterException(
                    "fromDate and toDate are only allowed when dateRange is CUSTOM."
            );
        }

        if (effectiveRange == DashboardDateRange.ALL_TIME) {
            return new ResolvedDashboardPeriod(effectiveRange, zoneId.getId(), null, null);
        }

        LocalDate today = LocalDate.now(clock.withZone(zoneId));
        LocalDate startDate;
        LocalDate endDateExclusive;

        switch (effectiveRange) {
            case TODAY -> {
                startDate = today;
                endDateExclusive = today.plusDays(1);
            }
            case THIS_WEEK -> {
                startDate = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                endDateExclusive = startDate.plusWeeks(1);
            }
            case LAST_7_DAYS -> {
                startDate = today.minusDays(6);
                endDateExclusive = today.plusDays(1);
            }
            case LAST_30_DAYS -> {
                startDate = today.minusDays(29);
                endDateExclusive = today.plusDays(1);
            }
            case LAST_90_DAYS -> {
                startDate = today.minusDays(89);
                endDateExclusive = today.plusDays(1);
            }
            case THIS_MONTH -> {
                startDate = today.withDayOfMonth(1);
                endDateExclusive = startDate.plusMonths(1);
            }
            case LAST_MONTH -> {
                endDateExclusive = today.withDayOfMonth(1);
                startDate = endDateExclusive.minusMonths(1);
            }
            case THIS_YEAR -> {
                startDate = today.withDayOfYear(1);
                endDateExclusive = startDate.plusYears(1);
            }
            default -> throw new InvalidRequestParameterException("Unsupported dateRange: " + effectiveRange);
        }

        Instant from = startDate.atStartOfDay(zoneId).toInstant();
        Instant to = endDateExclusive.atStartOfDay(zoneId).toInstant();
        return new ResolvedDashboardPeriod(effectiveRange, zoneId.getId(), from, to);
    }

    private ZoneId resolveZoneId(String rawTimezone) {
        if (rawTimezone == null || rawTimezone.isBlank()) {
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        try {
            return ZoneId.of(rawTimezone.trim());
        } catch (DateTimeException ex) {
            throw new InvalidRequestParameterException("Invalid timezone identifier.");
        }
    }
}
