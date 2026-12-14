package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.config.QuietHoursService;
import com.alcovia.engine.model.NotificationLog;
import com.alcovia.engine.model.Student;
import com.alcovia.engine.model.SystemConfig;
import com.alcovia.engine.repository.NotificationLogRepository;
import com.alcovia.engine.repository.StudentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Delivers queued notifications. Guarantees:
 * <ul>
 *   <li>one row per transaction, claimed with FOR UPDATE SKIP LOCKED: two workers never send the same row</li>
 *   <li>transient errors are retried with backoff (maxSendAttempts); permanent errors fail over immediately</li>
 *   <li>when a channel is exhausted we fall back to the fallback channel; if that fails too the row becomes
 *       UNDELIVERED and shows up in the admin "Needs attention" list - nothing fails silently</li>
 *   <li>SCHEDULED messages that come due inside quiet hours are moved to the quiet-hours end, not dropped</li>
 *   <li>a restart loses nothing: queued rows are persisted and simply picked up again</li>
 * </ul>
 */
@Service
public class OutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);

    private final NotificationLogRepository logRepo;
    private final StudentRepository studentRepo;
    private final MockGateway gateway;
    private final ClockService clock;
    private final QuietHoursService quiet;
    private final TransactionTemplate tx;

    public OutboxWorker(NotificationLogRepository logRepo, StudentRepository studentRepo, MockGateway gateway,
                        ClockService clock, QuietHoursService quiet, PlatformTransactionManager tm) {
        this.logRepo = logRepo;
        this.studentRepo = studentRepo;
        this.gateway = gateway;
        this.clock = clock;
        this.quiet = quiet;
        this.tx = new TransactionTemplate(tm);
    }

    @Scheduled(fixedDelay = 3000)
    public void tick() {
        try {
            processDue();
        } catch (Exception e) {
            log.error("Outbox tick failed (will retry on next tick)", e);
        }
    }

    /** Processes everything due right now. Fallback rows created along the way are handled in the same pass. */
    public int processDue() {
        int handled = 0;
        for (int pass = 0; pass < 5; pass++) { // a few passes so primary -> fallback happens in one call
            List<NotificationLog> due = logRepo
                    .findTop100ByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc("QUEUED", clock.now());
            if (due.isEmpty()) {
                break;
            }
            int progressed = 0;
            for (NotificationLog n : due) {
                UUID id = n.getId();
                try {
                    Boolean done = tx.execute(st -> deliver(id));
                    if (Boolean.TRUE.equals(done)) {
                        progressed++;
                    }
                } catch (Exception e) {
                    log.error("Delivery of {} crashed; row stays QUEUED and will be retried", id, e);
                }
            }
            handled += progressed;
            if (progressed == 0) {
                break;
            }
        }
        return handled;
    }

    /** @return true if the row changed state (sent / retried / failed over), false if it was left untouched. */
    private boolean deliver(UUID id) {
        NotificationLog n = logRepo.lockQueued(id).orElse(null);
        if (n == null) {
            return false; // someone else has it, or it is no longer queued
        }
        Instant now = clock.now();
        if (n.getNextAttemptAt().isAfter(now)) {
            return false;
        }
        String mode = n.getDeliveryMode();
        if (!"OVERRIDE".equals(mode)) {
            Student s = studentRepo.findById(n.getStudentId()).orElse(null);
            if (s != null && s.isAutomationPaused()) {
                return false; // held while paused; resumes automatically
            }
        }
        if ("SCHEDULED".equals(mode)) {
            Instant allowed = quiet.adjustForQuietHours(now);
            if (allowed.isAfter(now)) {
                n.setNextAttemptAt(allowed); // pushed to the end of quiet hours (e.g. 8 AM IST)
                return true;
            }
        }

        SystemConfig cfg = clock.getConfig();
        int attempt = n.getAttempts() + 1;
        n.setAttempts(attempt);
        try {
            gateway.send(n.getChannel(), n.getRecipientAddress(), n.getMessageBody(), attempt);
            n.setStatus("SENT");
            n.setSentAt(now);
            n.setErrorMessage(null);
            n.setFailureCode(null);
        } catch (MockGateway.DeliveryException e) {
            n.setErrorMessage(e.getMessage());
            n.setFailureCode(e.getCode());
            if (!e.isPermanent() && attempt < cfg.getMaxSendAttempts()) {
                n.setNextAttemptAt(now.plusSeconds(60L * cfg.getRetryBackoffMinutes() * attempt)); // linear backoff
            } else if (n.getFallbackChannel() != null && n.getFallbackAddress() != null) {
                n.setStatus("FAILED");
                queueFallback(n, now);
            } else {
                n.setStatus("UNDELIVERED");
            }
        }
        return true;
    }

    private void queueFallback(NotificationLog failed, Instant now) {
        String dedup = failed.getDedupKey() + "|FALLBACK";
        if (logRepo.existsByDedupKey(dedup)) {
            return;
        }
        NotificationLog fb = new NotificationLog();
        fb.setStudentId(failed.getStudentId());
        fb.setRecipientRole(failed.getRecipientRole());
        fb.setRecipientAddress(failed.getFallbackAddress());
        fb.setChannel(failed.getFallbackChannel());
        fb.setKind(failed.getKind());
        fb.setMessageBody(failed.getMessageBody());
        fb.setDeliveryMode(failed.getDeliveryMode());
        fb.setStatus("QUEUED");
        fb.setNextAttemptAt(now);
        fb.setCreatedAt(now);
        fb.setFallbackOfId(failed.getId());
        fb.setDedupKey(dedup);
        logRepo.save(fb);
    }
}
