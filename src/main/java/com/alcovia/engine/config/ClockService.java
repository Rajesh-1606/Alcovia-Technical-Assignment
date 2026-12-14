package com.alcovia.engine.config;

import com.alcovia.engine.model.SystemConfig;
import com.alcovia.engine.repository.SystemConfigRepository;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

/**
 * The single source of "now". The fast-forward offset is persisted in the DB, so a restart keeps the
 * simulated time. All business logic reasons in IST regardless of the server's own timezone.
 */
@Service
public class ClockService {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final SystemConfigRepository configRepo;

    public ClockService(SystemConfigRepository configRepo) {
        this.configRepo = configRepo;
    }

    public SystemConfig getConfig() {
        return configRepo.findById(1L).orElseGet(() -> configRepo.save(new SystemConfig()));
    }

    public Instant now() {
        return Instant.now().plus(getConfig().getClockOffsetMinutes(), ChronoUnit.MINUTES);
    }

    public ZonedDateTime nowIst() {
        return now().atZone(IST);
    }

    public void fastForwardMinutes(long minutes) {
        SystemConfig cfg = getConfig();
        cfg.setClockOffsetMinutes(cfg.getClockOffsetMinutes() + minutes);
        configRepo.save(cfg);
    }

    /**
     * Jumps forward to the next time the IST wall clock shows {@code targetHour}:00. The offset is whole
     * minutes, so we round UP: we land at most a minute after the target, never before it (landing at
     * 07:59:30 would still be inside quiet hours when jumping to 8 AM).
     */
    public void jumpToIstHour(int targetHour) {
        Instant now = now();
        long seconds = Duration.between(now, nextIstHour(now, targetHour)).toSeconds();
        fastForwardMinutes((seconds + 59) / 60);
    }

    /** Next instant strictly after {@code from} when the IST clock reads {@code hour}:00. */
    public Instant nextIstHour(Instant from, int hour) {
        ZonedDateTime t = from.atZone(IST).withHour(hour).withMinute(0).withSecond(0).withNano(0);
        if (!t.toInstant().isAfter(from)) {
            t = t.plusDays(1);
        }
        return t.toInstant();
    }

    public void resetClock() {
        SystemConfig cfg = getConfig();
        cfg.setClockOffsetMinutes(0L);
        configRepo.save(cfg);
    }
}
