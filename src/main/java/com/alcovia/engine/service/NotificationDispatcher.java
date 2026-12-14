package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.model.NotificationLog;
import com.alcovia.engine.model.Student;
import com.alcovia.engine.repository.NotificationLogRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Writes messages to the outbox. Nothing is sent here: rows are inserted in the SAME transaction as the
 * state change that caused them, so either both happen or neither does (no lost / phantom messages after
 * a crash). {@link OutboxWorker} does the actual delivery with retry, fallback and quiet hours.
 * Every row has a unique dedupKey, so queueing the same logical message twice is a no-op.
 */
@Service
public class NotificationDispatcher {

    public enum Mode {
        /** Normal automation: obeys quiet hours and the student's pause switch. */
        SCHEDULED,
        /** Direct response to a user action (e.g. form submitted): sent now, even in quiet hours. */
        IMMEDIATE,
        /** Admin manual resend: sent now, even if the student is paused. */
        OVERRIDE
    }

    private final NotificationLogRepository logRepo;
    private final ClockService clock;

    public NotificationDispatcher(NotificationLogRepository logRepo, ClockService clock) {
        this.logRepo = logRepo;
        this.clock = clock;
    }

    /** Parent: phone (WhatsApp, falling back to SMS) AND email. */
    public void toParent(Student s, String kind, String key, String body, Mode mode) {
        phone(s, "PARENT", s.getParentPhone(), kind, key, body, mode);
        enqueue(s, "PARENT", "EMAIL", s.getParentEmail(), null, null, kind, key, body, mode);
    }

    /** Student: phone if known (WhatsApp -> SMS fallback) plus an in-app push. */
    public void toStudent(Student s, String kind, String key, String body, Mode mode) {
        toStudentPhone(s, kind, key, body, mode);
        enqueue(s, "STUDENT", "PUSH", "app:" + s.getAppToken().substring(0, 8), null, null, kind, key, body, mode);
    }

    /** Student phone only (used for the APK link, which needs a number). */
    public void toStudentPhone(Student s, String kind, String key, String body, Mode mode) {
        if (s.getStudentPhone() != null && !s.getStudentPhone().isBlank()) {
            phone(s, "STUDENT", s.getStudentPhone(), kind, key, body, mode);
        }
    }

    public void toCro(Student s, String kind, String key, String body, Mode mode) {
        String email = s.getAssignedCro().toLowerCase().replaceAll("[^a-z0-9._-]", "") + "@alcovia.com";
        enqueue(s, "CRO", "EMAIL", email, null, null, kind, key, body, mode);
    }

    private void phone(Student s, String role, String number, String kind, String key, String body, Mode mode) {
        enqueue(s, role, "WHATSAPP", number, "SMS", number, kind, key, body, mode);
    }

    private void enqueue(Student s, String role, String channel, String address, String fbChannel, String fbAddress,
                         String kind, String key, String body, Mode mode) {
        String dedup = key + "|" + role + "|" + channel;
        if (address == null || address.isBlank() || logRepo.existsByDedupKey(dedup)) {
            return; // no address, or the exact same logical message was already queued
        }
        Instant now = clock.now();
        NotificationLog n = new NotificationLog();
        n.setStudentId(s.getId());
        n.setRecipientRole(role);
        n.setRecipientAddress(address);
        n.setChannel(channel);
        n.setFallbackChannel(fbChannel);
        n.setFallbackAddress(fbAddress);
        n.setKind(kind);
        n.setMessageBody(body);
        n.setStatus("QUEUED");
        n.setDeliveryMode(mode.name());
        n.setNextAttemptAt(now);
        n.setCreatedAt(now);
        n.setDedupKey(dedup);
        logRepo.save(n);
    }
}
