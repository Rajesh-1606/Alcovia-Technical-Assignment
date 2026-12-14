package com.alcovia.engine.config;

import com.alcovia.engine.model.SystemConfig;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZonedDateTime;

/**
 * Quiet hours in IST (default 8 PM - 8 AM). Works for windows that wrap midnight (20 -> 8) and for
 * same-day windows (e.g. 13 -> 15). A time inside the window is pushed to the window's end,
 * never skipped and never sent early.
 */
@Service
public class QuietHoursService {

    private final ClockService clockService;

    public QuietHoursService(ClockService clockService) {
        this.clockService = clockService;
    }

    public boolean isQuiet(Instant time) {
        SystemConfig cfg = clockService.getConfig();
        return isQuiet(time, cfg.getQuietHoursStartHourIst(), cfg.getQuietHoursEndHourIst());
    }

    static boolean isQuiet(Instant time, int start, int end) {
        if (start == end) {
            return false; // empty window (the admin form rejects it anyway)
        }
        int hour = time.atZone(ClockService.IST).getHour();
        return start > end ? (hour >= start || hour < end) : (hour >= start && hour < end);
    }

    /** Returns {@code candidate} if it is outside quiet hours, otherwise the next quiet-hours end. */
    public Instant adjustForQuietHours(Instant candidate) {
        SystemConfig cfg = clockService.getConfig();
        return adjust(candidate, cfg.getQuietHoursStartHourIst(), cfg.getQuietHoursEndHourIst());
    }

    static Instant adjust(Instant candidate, int start, int end) {
        if (!isQuiet(candidate, start, end)) {
            return candidate;
        }
        ZonedDateTime ist = candidate.atZone(ClockService.IST);
        ZonedDateTime atEnd = ist.withHour(end).withMinute(0).withSecond(0).withNano(0);
        if (!atEnd.toInstant().isAfter(candidate)) {
            atEnd = atEnd.plusDays(1);
        }
        return atEnd.toInstant();
    }
}
