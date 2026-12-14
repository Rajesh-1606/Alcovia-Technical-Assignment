package com.alcovia.engine.config;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.*;

class QuietHoursServiceTest {

    private static Instant ist(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, ClockService.IST).toInstant();
    }

    @Test
    void ten_pm_is_pushed_to_8am_next_day() {
        assertEquals(ist(15, 8, 0), QuietHoursService.adjust(ist(14, 22, 0), 20, 8));
    }

    @Test
    void early_morning_is_pushed_to_8am_same_day() {
        assertEquals(ist(14, 8, 0), QuietHoursService.adjust(ist(14, 2, 30), 20, 8));
    }

    @Test
    void boundaries() {
        assertFalse(QuietHoursService.isQuiet(ist(14, 8, 0), 20, 8), "8:00 AM is allowed");
        assertFalse(QuietHoursService.isQuiet(ist(14, 19, 59), 20, 8), "7:59 PM is allowed");
        assertTrue(QuietHoursService.isQuiet(ist(14, 20, 0), 20, 8), "8:00 PM is quiet");
        assertTrue(QuietHoursService.isQuiet(ist(14, 7, 59), 20, 8), "7:59 AM is quiet");
        assertEquals(ist(14, 12, 0), QuietHoursService.adjust(ist(14, 12, 0), 20, 8), "daytime unchanged");
    }

    @Test
    void same_day_window_works_too() {
        assertEquals(ist(14, 15, 0), QuietHoursService.adjust(ist(14, 13, 30), 13, 15));
        assertEquals(ist(14, 16, 0), QuietHoursService.adjust(ist(14, 16, 0), 13, 15));
    }

    @Test
    void server_timezone_is_irrelevant() {
        // The same instant expressed in UTC (2026-12-14 16:30Z = 22:00 IST) is still pushed to 8 AM IST.
        Instant utc = ZonedDateTime.parse("2026-12-14T16:30:00Z").toInstant();
        assertEquals(ist(15, 8, 0), QuietHoursService.adjust(utc, 20, 8));
    }
}
