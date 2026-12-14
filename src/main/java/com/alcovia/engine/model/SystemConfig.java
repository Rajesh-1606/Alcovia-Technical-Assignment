package com.alcovia.engine.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/** Single-row, admin-editable configuration. Everything here is changeable without a deploy. */
@Entity
@Table(name = "system_config")
public class SystemConfig {

    public static final String DEFAULT_QUESTION_TREE = """
        [
          {
            "id": "q_exam",
            "text": "Are you currently preparing for a competitive exam (JEE / NEET / SAT)?",
            "options": ["Yes", "No"]
          },
          {
            "id": "q_exam_name",
            "text": "Which competitive exam are you targeting?",
            "options": ["JEE", "NEET", "SAT", "Other"],
            "showIf": {"questionId": "q_exam", "equals": "Yes"}
          },
          {
            "id": "q_exam_hours",
            "text": "How many hours a week do you spend on exam prep?",
            "hint": "Only shown because you said you are preparing for an exam.",
            "options": ["Under 10", "10-20", "20+"],
            "showIf": {"questionId": "q_exam", "equals": "Yes"}
          },
          {
            "id": "q_business",
            "text": "Do you already have a startup or business idea you want to build?",
            "options": ["Yes", "No"]
          },
          {
            "id": "q_business_stage",
            "text": "What stage is your business idea at?",
            "options": ["Just an idea", "Building prototype", "Already have customers"],
            "showIf": {"questionId": "q_business", "equals": "Yes"}
          },
          {
            "id": "q_business_interest",
            "text": "Would you like us to match you with a founder-mentor to explore ideas?",
            "options": ["Yes", "Not now"],
            "showIf": {"questionId": "q_business", "equals": "No"}
          },
          {
            "id": "q_study_hours",
            "text": "How many hours per day can you dedicate to Alcovia?",
            "options": ["1 hour", "2 hours", "3+ hours"]
          }
        ]
        """;

    public static final String DEFAULT_QUESTIONS_REMINDER =
            "Reminder #{count}: {studentName}, you are almost done! Finish your Alcovia setup questions: {link}";

    @Id
    private Long id = 1L;

    // ---- Reminder policy ----
    @Min(value = 1, message = "Must be at least 1 hour") @Max(value = 168, message = "Must be at most 168 hours")
    private int reminderIntervalHours = 4;

    @Min(value = 0, message = "Hour must be 0-23") @Max(value = 23, message = "Hour must be 0-23")
    private int quietHoursStartHourIst = 20;

    @Min(value = 0, message = "Hour must be 0-23") @Max(value = 23, message = "Hour must be 0-23")
    private int quietHoursEndHourIst = 8;

    @Min(value = 1, message = "Must be at least 1") @Max(value = 50, message = "Must be at most 50")
    private int maxRemindersBeforeEscalation = 6;

    @Min(value = 1, message = "Must be at least 1 hour") @Max(value = 720, message = "Must be at most 720 hours")
    private int tokenExpiryHours = 48;

    @Min(value = 1, message = "Must be at least 1 hour") @Max(value = 720, message = "Must be at most 720 hours")
    private int stuckThresholdHours = 24;

    // ---- Delivery policy ----
    @Min(value = 1, message = "Must be 1-10") @Max(value = 10, message = "Must be 1-10")
    private int maxSendAttempts = 3;

    @Min(value = 1, message = "Must be 1-120 minutes") @Max(value = 120, message = "Must be 1-120 minutes")
    private int retryBackoffMinutes = 5;

    // ---- Stage 6 ----
    @Min(value = 0, message = "Hour must be 0-23") @Max(value = 23, message = "Hour must be 0-23")
    private int dailyLogCheckHourIst = 18;

    @Min(value = 1, message = "Must be 1-30") @Max(value = 30, message = "Must be 1-30")
    private int parentNudgeAfterMissedDays = 2;

    @Min(value = 1, message = "Must be 1-60") @Max(value = 60, message = "Must be 1-60")
    private int inactivityEscalationDays = 3;

    // ---- Time machine (demo) ----
    private long clockOffsetMinutes = 0L;

    @NotBlank(message = "Question tree is required")
    @Column(columnDefinition = "TEXT")
    private String questionTreeJson = DEFAULT_QUESTION_TREE;

    // ---- Message templates ----
    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String parentLinkTemplate = "Hi {parentName}, welcome to Alcovia! Please complete {studentName}'s onboarding form (link valid for {expiryHours}h): {link}";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String appLinkTemplate = "Thanks {parentName}! Download the Alcovia app for {studentName} and log in: {link}";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String reminderTemplate = "Reminder #{count}: {parentName}, please complete {studentName}'s Alcovia onboarding form: {link}";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String appReminderTemplate = "Reminder #{count}: please install the Alcovia app for {studentName} and log in for the first time: {link}";

    // DEFAULT '' lets Hibernate add this NOT NULL column to an existing system_config row; the getter falls back to the real default when blank.
    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT DEFAULT ''")
    private String questionsReminderTemplate = DEFAULT_QUESTIONS_REMINDER;

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String croNewStudentTemplate = "New student {studentName} entered onboarding via {source}. Parent: {parentName} ({parentPhone}, {parentEmail}).";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String croReminderTemplate = "FYI: {studentName} - '{step}' still pending after {count} reminder(s). Parent: {parentName} ({parentPhone}).";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String croEscalationTemplate = "ESCALATION: {studentName} is stuck at '{step}' after {count} reminders. Please call {parentName} on {parentPhone}.";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String studentNudgeTemplate = "Hi {studentName}, you haven't logged today's study session yet. It takes a minute: {link}";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String parentNudgeTemplate = "Hi {parentName}, {studentName} hasn't logged study work for {days} day(s). A gentle nudge from you will help!";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String croInactivityTemplate = "INACTIVITY: {studentName} has not logged work for {days} days (last log: {lastLog}). Student and parent were already nudged. Please reach out.";

    @NotBlank(message = "Template is required") @Column(columnDefinition = "TEXT")
    private String sessionMissedTemplate = "{studentName} missed the mentor session ({detail}). Please reschedule it from the app.";

    public Long getId() { return id; }
    public int getReminderIntervalHours() { return reminderIntervalHours; }
    public void setReminderIntervalHours(int v) { this.reminderIntervalHours = v; }
    public int getQuietHoursStartHourIst() { return quietHoursStartHourIst; }
    public void setQuietHoursStartHourIst(int v) { this.quietHoursStartHourIst = v; }
    public int getQuietHoursEndHourIst() { return quietHoursEndHourIst; }
    public void setQuietHoursEndHourIst(int v) { this.quietHoursEndHourIst = v; }
    public int getMaxRemindersBeforeEscalation() { return maxRemindersBeforeEscalation; }
    public void setMaxRemindersBeforeEscalation(int v) { this.maxRemindersBeforeEscalation = v; }
    public int getTokenExpiryHours() { return tokenExpiryHours; }
    public void setTokenExpiryHours(int v) { this.tokenExpiryHours = v; }
    public int getStuckThresholdHours() { return stuckThresholdHours; }
    public void setStuckThresholdHours(int v) { this.stuckThresholdHours = v; }
    public int getMaxSendAttempts() { return maxSendAttempts; }
    public void setMaxSendAttempts(int v) { this.maxSendAttempts = v; }
    public int getRetryBackoffMinutes() { return retryBackoffMinutes; }
    public void setRetryBackoffMinutes(int v) { this.retryBackoffMinutes = v; }
    public int getDailyLogCheckHourIst() { return dailyLogCheckHourIst; }
    public void setDailyLogCheckHourIst(int v) { this.dailyLogCheckHourIst = v; }
    public int getParentNudgeAfterMissedDays() { return parentNudgeAfterMissedDays; }
    public void setParentNudgeAfterMissedDays(int v) { this.parentNudgeAfterMissedDays = v; }
    public int getInactivityEscalationDays() { return inactivityEscalationDays; }
    public void setInactivityEscalationDays(int v) { this.inactivityEscalationDays = v; }
    public long getClockOffsetMinutes() { return clockOffsetMinutes; }
    public void setClockOffsetMinutes(long v) { this.clockOffsetMinutes = v; }
    public String getQuestionTreeJson() { return questionTreeJson; }
    public void setQuestionTreeJson(String v) { this.questionTreeJson = v; }
    public String getParentLinkTemplate() { return parentLinkTemplate; }
    public void setParentLinkTemplate(String v) { this.parentLinkTemplate = v; }
    public String getAppLinkTemplate() { return appLinkTemplate; }
    public void setAppLinkTemplate(String v) { this.appLinkTemplate = v; }
    public String getReminderTemplate() { return reminderTemplate; }
    public void setReminderTemplate(String v) { this.reminderTemplate = v; }
    public String getAppReminderTemplate() { return appReminderTemplate; }
    public void setAppReminderTemplate(String v) { this.appReminderTemplate = v; }
    /** Falls back to the default for databases created before this template existed. */
    public String getQuestionsReminderTemplate() {
        return questionsReminderTemplate == null || questionsReminderTemplate.isBlank() ? DEFAULT_QUESTIONS_REMINDER : questionsReminderTemplate;
    }
    public void setQuestionsReminderTemplate(String v) { this.questionsReminderTemplate = v; }
    public String getCroNewStudentTemplate() { return croNewStudentTemplate; }
    public void setCroNewStudentTemplate(String v) { this.croNewStudentTemplate = v; }
    public String getCroReminderTemplate() { return croReminderTemplate; }
    public void setCroReminderTemplate(String v) { this.croReminderTemplate = v; }
    public String getCroEscalationTemplate() { return croEscalationTemplate; }
    public void setCroEscalationTemplate(String v) { this.croEscalationTemplate = v; }
    public String getStudentNudgeTemplate() { return studentNudgeTemplate; }
    public void setStudentNudgeTemplate(String v) { this.studentNudgeTemplate = v; }
    public String getParentNudgeTemplate() { return parentNudgeTemplate; }
    public void setParentNudgeTemplate(String v) { this.parentNudgeTemplate = v; }
    public String getCroInactivityTemplate() { return croInactivityTemplate; }
    public void setCroInactivityTemplate(String v) { this.croInactivityTemplate = v; }
    public String getSessionMissedTemplate() { return sessionMissedTemplate; }
    public void setSessionMissedTemplate(String v) { this.sessionMissedTemplate = v; }
}
