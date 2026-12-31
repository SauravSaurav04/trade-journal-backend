package com.selfedge.service;

import com.selfedge.dto.dashboard.DashboardDateRange;
import com.selfedge.dto.dashboard.ResolvedDashboardPeriod;
import com.selfedge.exception.InvalidRequestParameterException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DashboardDateRangeResolverTest {

    // Wednesday 2026-12-30T10:15:00Z
    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-30T10:15:00Z");
    private final DashboardDateRangeResolver resolver =
            new DashboardDateRangeResolver(Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC));

    @Test
    void defaultsToTodayInUtc() {
        ResolvedDashboardPeriod period = resolver.resolve(null, null, null, null);
        assertEquals(DashboardDateRange.TODAY, period.dateRange());
        assertEquals("UTC", period.timezone());
        assertEquals(Instant.parse("2026-12-30T00:00:00Z"), period.from());
        assertEquals(Instant.parse("2026-12-31T00:00:00Z"), period.to());
    }

    @Test
    void resolvesAllCalendarPresetsAccurately() {
        // THIS_WEEK: Monday 2026-12-28 through Sunday 2027-01-03 (exclusive Monday 2027-01-04)
        ResolvedDashboardPeriod thisWeek = resolver.resolve(DashboardDateRange.THIS_WEEK, "UTC", null, null);
        assertEquals(Instant.parse("2026-12-28T00:00:00Z"), thisWeek.from());
        assertEquals(Instant.parse("2027-01-04T00:00:00Z"), thisWeek.to());

        // LAST_7_DAYS: 2026-12-24..2026-12-30 inclusive
        ResolvedDashboardPeriod last7 = resolver.resolve(DashboardDateRange.LAST_7_DAYS, "UTC", null, null);
        assertEquals(Instant.parse("2026-12-24T00:00:00Z"), last7.from());
        assertEquals(Instant.parse("2026-12-31T00:00:00Z"), last7.to());

        // LAST_30_DAYS: 2026-12-01..2026-12-30 inclusive
        ResolvedDashboardPeriod last30 = resolver.resolve(DashboardDateRange.LAST_30_DAYS, "UTC", null, null);
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), last30.from());
        assertEquals(Instant.parse("2026-12-31T00:00:00Z"), last30.to());

        // LAST_90_DAYS: 2026-10-02..2026-12-30 inclusive
        ResolvedDashboardPeriod last90 = resolver.resolve(DashboardDateRange.LAST_90_DAYS, "UTC", null, null);
        assertEquals(Instant.parse("2026-10-02T00:00:00Z"), last90.from());
        assertEquals(Instant.parse("2026-12-31T00:00:00Z"), last90.to());

        // THIS_MONTH: December 2026
        ResolvedDashboardPeriod thisMonth = resolver.resolve(DashboardDateRange.THIS_MONTH, "UTC", null, null);
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), thisMonth.from());
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), thisMonth.to());

        // LAST_MONTH: November 2026
        ResolvedDashboardPeriod lastMonth = resolver.resolve(DashboardDateRange.LAST_MONTH, "UTC", null, null);
        assertEquals(Instant.parse("2026-11-01T00:00:00Z"), lastMonth.from());
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), lastMonth.to());

        // THIS_YEAR: 2026
        ResolvedDashboardPeriod thisYear = resolver.resolve(DashboardDateRange.THIS_YEAR, "UTC", null, null);
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), thisYear.from());
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), thisYear.to());

        // ALL_TIME
        ResolvedDashboardPeriod allTime = resolver.resolve(DashboardDateRange.ALL_TIME, "UTC", null, null);
        assertNull(allTime.from());
        assertNull(allTime.to());
    }

    @Test
    void handlesDstSpringForwardAndFallBackWithoutAssuming24Hours() {
        // Spring forward in America/New_York: 2026-03-08 is a 23-hour day
        ResolvedDashboardPeriod springForward = resolver.resolve(
                DashboardDateRange.CUSTOM,
                "America/New_York",
                LocalDate.of(2026, 3, 8),
                LocalDate.of(2026, 3, 8)
        );
        assertEquals(Instant.parse("2026-03-08T05:00:00Z"), springForward.from());
        assertEquals(Instant.parse("2026-03-09T04:00:00Z"), springForward.to());
        assertEquals(Duration.ofHours(23), Duration.between(springForward.from(), springForward.to()));

        // Fall back in America/New_York: 2026-11-01 is a 25-hour day
        ResolvedDashboardPeriod fallBack = resolver.resolve(
                DashboardDateRange.CUSTOM,
                "America/New_York",
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 1)
        );
        assertEquals(Instant.parse("2026-11-01T04:00:00Z"), fallBack.from());
        assertEquals(Instant.parse("2026-11-02T05:00:00Z"), fallBack.to());
        assertEquals(Duration.ofHours(25), Duration.between(fallBack.from(), fallBack.to()));
    }

    @Test
    void rejectsInvalidTimezoneAndCustomParameterCombinations() {
        assertThrows(InvalidRequestParameterException.class, () ->
                resolver.resolve(DashboardDateRange.TODAY, "Invalid/Zone", null, null));
        assertThrows(InvalidRequestParameterException.class, () ->
                resolver.resolve(DashboardDateRange.CUSTOM, "UTC", LocalDate.of(2026, 12, 1), null));
        assertThrows(InvalidRequestParameterException.class, () ->
                resolver.resolve(DashboardDateRange.CUSTOM, "UTC", null, LocalDate.of(2026, 12, 10)));
        assertThrows(InvalidRequestParameterException.class, () ->
                resolver.resolve(DashboardDateRange.CUSTOM, "UTC",
                        LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1)));
        assertThrows(InvalidRequestParameterException.class, () ->
                resolver.resolve(DashboardDateRange.THIS_MONTH, "UTC",
                        LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)));
    }
}
