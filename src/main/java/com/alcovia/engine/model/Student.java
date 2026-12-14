package com.alcovia.engine.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "students")
public class Student {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Idempotency key for Stage 1: payment id, or a deterministic key for admin trials. */
    @Column(nullable = false, unique = true)
    private String externalEventId;

    @Column(nullable = false)
    private String triggerSource; // PAYMENT or TRIAL

    @Column(nullable = false)
    private String studentName;
    private String studentPhone;

    @Column(nullable = false)
    private String parentName;
    @Column(nullable = false)
    private String parentPhone;
    @Column(nullable = false)
    private String parentEmail;
    @Column(nullable = false)
    private String assignedCro;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OnboardingStage stage = OnboardingStage.TRIGGERED;

    @Column(nullable = false)
    private boolean automationPaused = false;

    /** Set when max reminders were reached and the CRO has been asked to step in. */
    @Column(nullable = false)
    private boolean escalated = false;

    /** Parent form link token (expires). */
    @Column(unique = true)
    private String onboardingToken;
    private Instant tokenExpiresAt;

    /** Student app token (no expiry): used by the tracked APK link and the student app URLs. */
    @Column(unique = true)
    private String appToken;

    private int reminderCount = 0;

    /** Bumped on every stage change / restart so reminder job keys never collide with older ones. */
    private int automationCycle = 0;

    private Instant downloadedAt;
    private Instant firstLoginAt;

    // Stage 6
    private Instant lastStudyLogAt;
    private int consecutiveMissedLogs = 0;
    private boolean inactivityEscalated = false;

    @Column(nullable = false)
    private Instant stageEnteredAt;
    @Column(nullable = false)
    private Instant createdAt;

    @Column(columnDefinition = "TEXT")
    private String onboardingAnswersJson = "{}";

    public UUID getId() { return id; }
    public String getExternalEventId() { return externalEventId; }
    public void setExternalEventId(String v) { this.externalEventId = v; }
    public String getTriggerSource() { return triggerSource; }
    public void setTriggerSource(String v) { this.triggerSource = v; }
    public String getStudentName() { return studentName; }
    public void setStudentName(String v) { this.studentName = v; }
    public String getStudentPhone() { return studentPhone; }
    public void setStudentPhone(String v) { this.studentPhone = v; }
    public String getParentName() { return parentName; }
    public void setParentName(String v) { this.parentName = v; }
    public String getParentPhone() { return parentPhone; }
    public void setParentPhone(String v) { this.parentPhone = v; }
    public String getParentEmail() { return parentEmail; }
    public void setParentEmail(String v) { this.parentEmail = v; }
    public String getAssignedCro() { return assignedCro; }
    public void setAssignedCro(String v) { this.assignedCro = v; }
    public OnboardingStage getStage() { return stage; }
    public void setStage(OnboardingStage v) { this.stage = v; }
    public boolean isAutomationPaused() { return automationPaused; }
    public void setAutomationPaused(boolean v) { this.automationPaused = v; }
    public boolean isEscalated() { return escalated; }
    public void setEscalated(boolean v) { this.escalated = v; }
    public String getOnboardingToken() { return onboardingToken; }
    public void setOnboardingToken(String v) { this.onboardingToken = v; }
    public Instant getTokenExpiresAt() { return tokenExpiresAt; }
    public void setTokenExpiresAt(Instant v) { this.tokenExpiresAt = v; }
    public String getAppToken() { return appToken; }
    public void setAppToken(String v) { this.appToken = v; }
    public int getReminderCount() { return reminderCount; }
    public void setReminderCount(int v) { this.reminderCount = v; }
    public int getAutomationCycle() { return automationCycle; }
    public void setAutomationCycle(int v) { this.automationCycle = v; }
    public Instant getDownloadedAt() { return downloadedAt; }
    public void setDownloadedAt(Instant v) { this.downloadedAt = v; }
    public Instant getFirstLoginAt() { return firstLoginAt; }
    public void setFirstLoginAt(Instant v) { this.firstLoginAt = v; }
    public Instant getLastStudyLogAt() { return lastStudyLogAt; }
    public void setLastStudyLogAt(Instant v) { this.lastStudyLogAt = v; }
    public int getConsecutiveMissedLogs() { return consecutiveMissedLogs; }
    public void setConsecutiveMissedLogs(int v) { this.consecutiveMissedLogs = v; }
    public boolean isInactivityEscalated() { return inactivityEscalated; }
    public void setInactivityEscalated(boolean v) { this.inactivityEscalated = v; }
    public Instant getStageEnteredAt() { return stageEnteredAt; }
    public void setStageEnteredAt(Instant v) { this.stageEnteredAt = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt = v; }
    public String getOnboardingAnswersJson() { return onboardingAnswersJson; }
    public void setOnboardingAnswersJson(String v) { this.onboardingAnswersJson = v; }
}
