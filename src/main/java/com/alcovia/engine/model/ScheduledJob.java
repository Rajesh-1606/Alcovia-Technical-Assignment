package com.alcovia.engine.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "scheduled_jobs", indexes = {
    @Index(name = "idx_jobs_status_runat", columnList = "status, runAt")
})
public class ScheduledJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID studentId;

    @Column(nullable = false)
    private String jobType; // PARENT_FORM_REMINDER, APP_INSTALL_REMINDER, DAILY_LOG_CHECK

    @Column(nullable = false, unique = true)
    private String idempotencyKey;

    @Column(nullable = false)
    private Instant runAt;

    @Column(nullable = false)
    private String status = "PENDING"; // PENDING, COMPLETED, CANCELLED, FAILED

    private int attempts = 0;

    @Column(columnDefinition = "TEXT")
    private String lastError;

    public UUID getId() { return id; }
    public UUID getStudentId() { return studentId; }
    public void setStudentId(UUID v) { this.studentId = v; }
    public String getJobType() { return jobType; }
    public void setJobType(String v) { this.jobType = v; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String v) { this.idempotencyKey = v; }
    public Instant getRunAt() { return runAt; }
    public void setRunAt(Instant v) { this.runAt = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int v) { this.attempts = v; }
    public String getLastError() { return lastError; }
    public void setLastError(String v) { this.lastError = v; }
}
