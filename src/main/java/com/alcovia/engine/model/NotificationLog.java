package com.alcovia.engine.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Transactional outbox + delivery history in one table.
 * Rows are written in the same DB transaction as the state change that caused them (QUEUED) and
 * delivered later by OutboxWorker. status: QUEUED -> SENT | FAILED (fell back) | UNDELIVERED.
 */
@Entity
@Table(name = "notification_logs", indexes = {
        @Index(name = "idx_notif_status_next", columnList = "status, nextAttemptAt"),
        @Index(name = "idx_notif_student", columnList = "studentId")
})
public class NotificationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID studentId;
    @Column(nullable = false)
    private String recipientRole;     // PARENT, STUDENT, CRO
    @Column(nullable = false)
    private String recipientAddress;
    @Column(nullable = false)
    private String channel;           // WHATSAPP, SMS, EMAIL, PUSH
    @Column(nullable = false)
    private String kind;              // PARENT_LINK, APP_LINK, REMINDER, ESCALATION, NUDGE ...

    @Column(nullable = false, columnDefinition = "TEXT")
    private String messageBody;

    @Column(nullable = false)
    private String status = "QUEUED";

    /** SCHEDULED (respects quiet hours + pause) | IMMEDIATE (ignores quiet hours) | OVERRIDE (also ignores pause). */
    @Column(nullable = false)
    private String deliveryMode = "SCHEDULED";

    private int attempts = 0;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    @Column(columnDefinition = "TEXT")
    private String errorMessage;
    private String failureCode;       // INVALID_NUMBER, EMAIL_BOUNCED, GATEWAY_TIMEOUT ...

    private String fallbackChannel;
    private String fallbackAddress;
    private UUID fallbackOfId;

    @Column(nullable = false)
    private boolean acknowledged = false;

    /** Idempotency key: the same logical message can never be queued twice. */
    @Column(nullable = false, unique = true, length = 300)
    private String dedupKey;

    @Column(nullable = false)
    private Instant createdAt;
    private Instant sentAt;

    public UUID getId() { return id; }
    public UUID getStudentId() { return studentId; }
    public void setStudentId(UUID v) { this.studentId = v; }
    public String getRecipientRole() { return recipientRole; }
    public void setRecipientRole(String v) { this.recipientRole = v; }
    public String getRecipientAddress() { return recipientAddress; }
    public void setRecipientAddress(String v) { this.recipientAddress = v; }
    public String getChannel() { return channel; }
    public void setChannel(String v) { this.channel = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { this.kind = v; }
    public String getMessageBody() { return messageBody; }
    public void setMessageBody(String v) { this.messageBody = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public String getDeliveryMode() { return deliveryMode; }
    public void setDeliveryMode(String v) { this.deliveryMode = v; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int v) { this.attempts = v; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public void setNextAttemptAt(Instant v) { this.nextAttemptAt = v; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String v) { this.errorMessage = v; }
    public String getFailureCode() { return failureCode; }
    public void setFailureCode(String v) { this.failureCode = v; }
    public String getFallbackChannel() { return fallbackChannel; }
    public void setFallbackChannel(String v) { this.fallbackChannel = v; }
    public String getFallbackAddress() { return fallbackAddress; }
    public void setFallbackAddress(String v) { this.fallbackAddress = v; }
    public UUID getFallbackOfId() { return fallbackOfId; }
    public void setFallbackOfId(UUID v) { this.fallbackOfId = v; }
    public boolean isAcknowledged() { return acknowledged; }
    public void setAcknowledged(boolean v) { this.acknowledged = v; }
    public String getDedupKey() { return dedupKey; }
    public void setDedupKey(String v) { this.dedupKey = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt = v; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant v) { this.sentAt = v; }
}
