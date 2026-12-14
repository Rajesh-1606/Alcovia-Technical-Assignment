package com.alcovia.engine.util;

import com.alcovia.engine.config.ClockService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Template helper, used as ${@ui.ist(x)}. Every timestamp the admin sees is rendered in IST. */
@Component("ui")
public class UiHelper {

    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("dd MMM, hh:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm:ss a", Locale.ENGLISH);

    private final ClockService clock;

    public UiHelper(ClockService clock) {
        this.clock = clock;
    }

    public String ist(Instant t) {
        return t == null ? "-" : SHORT.format(t.atZone(ClockService.IST)) + " IST";
    }

    public String istFull(Instant t) {
        return t == null ? "-" : FULL.format(t.atZone(ClockService.IST)) + " IST";
    }

    /** "3h", "2d 4h", "<1h" */
    public String duration(Instant from, Instant to) {
        if (from == null || to == null) {
            return "-";
        }
        long hours = Math.max(0, Duration.between(from, to).toHours());
        if (hours < 1) {
            return "<1h";
        }
        return hours < 24 ? hours + "h" : (hours / 24) + "d " + (hours % 24) + "h";
    }

    public long hours(Instant from, Instant to) {
        return from == null || to == null ? 0 : Math.max(0, Duration.between(from, to).toHours());
    }

    /** Is {@code t} on the same IST calendar day as the engine's current time? */
    public boolean isToday(Instant t) {
        return t != null && t.atZone(ClockService.IST).toLocalDate().equals(clock.nowIst().toLocalDate());
    }

    /** Time from engine-now until {@code t}, e.g. "in 3h", or "due". */
    public String until(Instant t) {
        if (t == null) {
            return "-";
        }
        Instant now = clock.now();
        return t.isAfter(now) ? "in " + duration(now, t) : "due";
    }
}
