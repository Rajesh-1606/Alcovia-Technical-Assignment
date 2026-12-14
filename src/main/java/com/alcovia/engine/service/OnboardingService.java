package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.model.*;
import com.alcovia.engine.repository.NotificationLogRepository;
import com.alcovia.engine.repository.StudentRepository;
import com.alcovia.engine.service.NotificationDispatcher.Mode;
import com.alcovia.engine.util.Templates;
import com.alcovia.engine.util.Validators;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Stages 1-5: trigger, parent link, reminders/escalation, app link, first login, in-app questions.
 * Every state change and the messages it causes are written in ONE transaction (outbox pattern).
 */
@Service
public class OnboardingService {

    public record TriggerResult(Student student, boolean created) {}
    public enum TokenState { VALID, INVALID, EXPIRED, DONE }
    public record TokenView(TokenState state, Student student) {}
    public record FormResult(Student student, boolean alreadyDone) {}
    public static class LinkExpiredException extends RuntimeException {
        public LinkExpiredException(String m) { super(m); }
    }

    private final StudentRepository studentRepo;
    private final NotificationLogRepository logRepo;
    private final JobScheduler jobs;
    private final NotificationDispatcher dispatcher;
    private final ClockService clock;
    private final LinkService links;
    private final QuestionDecisionService questions;
    private final TransactionTemplate tx;

    public OnboardingService(StudentRepository studentRepo, NotificationLogRepository logRepo, JobScheduler jobs,
                             NotificationDispatcher dispatcher, ClockService clock, LinkService links,
                             QuestionDecisionService questions, PlatformTransactionManager tm) {
        this.studentRepo = studentRepo;
        this.logRepo = logRepo;
        this.jobs = jobs;
        this.dispatcher = dispatcher;
        this.clock = clock;
        this.links = links;
        this.questions = questions;
        this.tx = new TransactionTemplate(tm);
    }

    // ------------------------------------------------------------------ Stage 1 + 2

    /**
     * Single entry point for payment webhooks AND admin trials. Idempotent on eventId: a duplicate webhook,
     * a retry, a double click, or two concurrent requests all resolve to the same student, created once
     * (the unique constraint on externalEventId is the final arbiter for the concurrent case).
     */
    public TriggerResult trigger(String eventId, String source, String studentName, String parentName,
                                 String parentPhone, String parentEmail, String cro) {
        if (Validators.blank(eventId)) throw new IllegalArgumentException("Event / payment id is required.");
        if (Validators.blank(studentName)) throw new IllegalArgumentException("Student name is required.");
        if (Validators.blank(parentName)) throw new IllegalArgumentException("Parent name is required.");
        String phone = validPhone(parentPhone);
        String email = validEmail(parentEmail);

        var existing = studentRepo.findByExternalEventId(eventId.trim());
        if (existing.isPresent()) {
            return new TriggerResult(existing.get(), false);
        }
        try {
            Student created = tx.execute(st -> create(eventId.trim(), source, studentName.trim(), parentName.trim(),
                    phone, email, Validators.blank(cro) ? "CRO-Priya" : cro.trim()));
            return new TriggerResult(created, true);
        } catch (DataIntegrityViolationException race) {
            // A concurrent request created it between our check and our insert.
            return new TriggerResult(studentRepo.findByExternalEventId(eventId.trim()).orElseThrow(() -> race), false);
        }
    }

    private Student create(String eventId, String source, String studentName, String parentName,
                           String phone, String email, String cro) {
        Instant now = clock.now();
        Student s = new Student();
        s.setExternalEventId(eventId);
        s.setTriggerSource(source);
        s.setStudentName(studentName);
        s.setParentName(parentName);
        s.setParentPhone(phone);
        s.setParentEmail(email);
        s.setAssignedCro(cro);
        s.setAppToken(LinkService.newToken());
        s.setCreatedAt(now);
        s.setStage(OnboardingStage.PARENT_LINK_SENT);
        s.setStageEnteredAt(now);
        s.setAutomationCycle(1);
        links.ensureFreshToken(s, true);
        s = studentRepo.saveAndFlush(s); // fail fast on the unique constraint, BEFORE any message is queued

        sendParentLink(s, Mode.IMMEDIATE, "init");
        dispatcher.toCro(s, "CRO_NEW_STUDENT", "newstudent:" + s.getId(),
                Templates.render(clock.getConfig().getCroNewStudentTemplate(), vars(s)), Mode.IMMEDIATE);
        jobs.scheduleReminder(s, JobScheduler.PARENT_FORM_REMINDER, 1);
        return s;
    }

    private Map<String, Object> vars(Student s) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("studentName", s.getStudentName());
        v.put("parentName", s.getParentName());
        v.put("parentPhone", s.getParentPhone());
        v.put("parentEmail", s.getParentEmail());
        v.put("source", s.getTriggerSource());
        v.put("expiryHours", clock.getConfig().getTokenExpiryHours());
        return v;
    }

    private void sendParentLink(Student s, Mode mode, String tag) {
        Map<String, Object> v = vars(s);
        v.put("link", links.parentFormLink(s));
        dispatcher.toParent(s, "PARENT_LINK", "parentlink:" + s.getId() + ":" + tag,
                Templates.render(clock.getConfig().getParentLinkTemplate(), v), mode);
    }

    // ------------------------------------------------------------------ Stage 4: parent form

    @Transactional(readOnly = true)
    public TokenView inspect(String token) {
        Student s = studentRepo.findByOnboardingToken(token).orElse(null);
        if (s == null) return new TokenView(TokenState.INVALID, null);
        if (s.getStage() != OnboardingStage.PARENT_LINK_SENT) return new TokenView(TokenState.DONE, s);
        if (s.getTokenExpiresAt().isBefore(clock.now())) return new TokenView(TokenState.EXPIRED, s);
        return new TokenView(TokenState.VALID, s);
    }

    /** Parent submitted the form: webhook-style, immediate. Re-submits are harmless (alreadyDone). */
    @Transactional
    public FormResult completeParentForm(String token, String rawStudentPhone) {
        Student s = studentRepo.lockByOnboardingToken(token).orElseThrow(() ->
                new IllegalArgumentException("This link is invalid or has been replaced by a newer one. Please use the latest message we sent you."));
        if (s.getStage() != OnboardingStage.PARENT_LINK_SENT) {
            return new FormResult(s, true);
        }
        if (s.getTokenExpiresAt().isBefore(clock.now())) {
            throw new LinkExpiredException("This link has expired.");
        }
        String phone = null;
        if (!Validators.blank(rawStudentPhone)) {
            phone = Validators.normalizePhone(rawStudentPhone);
            if (phone == null) {
                throw new IllegalArgumentException("Enter a valid student mobile number (10-15 digits, optional +), or leave it blank.");
            }
        }
        jobs.cancelPending(s.getId());
        moveTo(s, OnboardingStage.APP_LINK_SENT);
        s.setStudentPhone(phone);
        sendApk(s, Mode.IMMEDIATE, "init");
        dispatcher.toCro(s, "CRO_FORM_DONE", "formdone:" + s.getId(),
                s.getParentName() + " completed the onboarding form for " + s.getStudentName() + "; app link sent.", Mode.IMMEDIATE);
        jobs.scheduleReminder(s, JobScheduler.APP_INSTALL_REMINDER, 1);
        return new FormResult(s, false);
    }

    /** "Request a new link" on the expired page. One new link per expired token (deduped). */
    @Transactional
    public void renewLink(String oldToken) {
        Student s = studentRepo.lockByOnboardingToken(oldToken).orElseThrow(() ->
                new IllegalArgumentException("This link is invalid or has already been replaced."));
        if (s.getStage() != OnboardingStage.PARENT_LINK_SENT) return;
        links.ensureFreshToken(s, true);
        sendParentLink(s, Mode.IMMEDIATE, "renew:" + oldToken.substring(0, 12));
    }

    private void sendApk(Student s, Mode mode, String tag) {
        Map<String, Object> v = vars(s);
        v.put("link", links.apkLink(s));
        String key = "apk:" + s.getId() + ":" + tag;
        dispatcher.toParent(s, "APP_LINK", key, Templates.render(clock.getConfig().getAppLinkTemplate(), v), mode);
        dispatcher.toStudentPhone(s, "APP_LINK", key, "Hi " + s.getStudentName()
                + "! Your parent set you up on Alcovia. Download the app and log in: " + v.get("link"), mode);
    }

    // ------------------------------------------------------------------ Stage 3 / 4: reminders (called by JobProcessor)

    public void processReminder(ScheduledJob job, Student s) {
        boolean form = JobScheduler.PARENT_FORM_REMINDER.equals(job.getJobType());
        boolean questionsStep = JobScheduler.QUESTIONS_REMINDER.equals(job.getJobType());
        OnboardingStage expected = form ? OnboardingStage.PARENT_LINK_SENT
                : (questionsStep ? OnboardingStage.IN_APP_ONBOARDING : OnboardingStage.APP_LINK_SENT);
        if (s.getStage() != expected || s.isEscalated()) {
            job.setStatus("CANCELLED"); // the student moved on: the reminder is obsolete
            return;
        }
        SystemConfig cfg = clock.getConfig();
        int count = s.getReminderCount() + 1;
        s.setReminderCount(count);
        String step = form ? "parent onboarding form" : (questionsStep ? "in-app onboarding questions" : "app install & first login");

        Map<String, Object> v = vars(s);
        v.put("count", count);
        v.put("step", step);
        v.put("link", form ? links.parentFormLink(s) : (questionsStep ? links.studentAppLink(s) : links.apkLink(s)));
        String keyBase = "rem:" + job.getJobType() + ":" + s.getId() + ":" + s.getAutomationCycle() + ":" + count;
        if (questionsStep) {
            // The student started but did not finish: nudge the student (phone + in-app push), copy the CRO.
            dispatcher.toStudent(s, "REMINDER", keyBase, Templates.render(cfg.getQuestionsReminderTemplate(), v), Mode.SCHEDULED);
        } else {
            String parentMsg = Templates.render(form ? cfg.getReminderTemplate() : cfg.getAppReminderTemplate(), v);
            dispatcher.toParent(s, "REMINDER", keyBase, parentMsg, Mode.SCHEDULED);
            if (!form) {
                dispatcher.toStudentPhone(s, "REMINDER", keyBase, parentMsg, Mode.SCHEDULED);
            }
        }
        dispatcher.toCro(s, "CRO_REMINDER", keyBase, Templates.render(cfg.getCroReminderTemplate(), v), Mode.SCHEDULED);

        if (count >= cfg.getMaxRemindersBeforeEscalation()) {
            s.setEscalated(true);
            dispatcher.toCro(s, "ESCALATION", "esc:" + keyBase, Templates.render(cfg.getCroEscalationTemplate(), v), Mode.SCHEDULED);
        } else {
            jobs.scheduleReminder(s, job.getJobType(), count + 1);
        }
    }

    // ------------------------------------------------------------------ Stage 4 -> 5: install / first login

    @Transactional
    public Student recordDownload(String appToken) {
        Student s = studentRepo.lockByAppToken(appToken).orElseThrow(() -> new NotFoundException("This download link is not valid."));
        if (s.getDownloadedAt() == null) {
            s.setDownloadedAt(clock.now());
        }
        return s;
    }

    /**
     * Install detection: the app calls this on its first authenticated launch ("first login"). A first login
     * is the only reliable proof that the app is installed AND used (download clicks and Play Store installs
     * can't tell us the student actually opened it). Idempotent.
     */
    @Transactional
    public Student recordFirstLogin(String appToken) {
        Student s = studentRepo.lockByAppToken(appToken).orElseThrow(() -> new NotFoundException("This app link is not valid."));
        if (s.getStage() == OnboardingStage.TRIGGERED || s.getStage() == OnboardingStage.PARENT_LINK_SENT) {
            throw new IllegalStateException("Your parent hasn't completed the onboarding form yet. Ask them to finish it first - the link is in their WhatsApp / email.");
        }
        if (s.getStage() == OnboardingStage.APP_LINK_SENT) {
            Instant now = clock.now();
            jobs.cancelPending(s.getId());
            moveTo(s, OnboardingStage.IN_APP_ONBOARDING);
            if (s.getFirstLoginAt() == null) s.setFirstLoginAt(now);
            dispatcher.toCro(s, "CRO_FIRST_LOGIN", "firstlogin:" + s.getId(),
                    s.getStudentName() + " installed the app and logged in for the first time.", Mode.SCHEDULED);
            jobs.scheduleReminder(s, JobScheduler.QUESTIONS_REMINDER, 1); // follow up if the questions are abandoned
        }
        return s;
    }

    // ------------------------------------------------------------------ Stage 5: adaptive questions

    @Transactional(readOnly = true)
    public Student byAppToken(String appToken) {
        return studentRepo.findByAppToken(appToken).orElseThrow(() -> new NotFoundException("This app link is not valid."));
    }

    /** @return true when this answer completed onboarding. */
    @Transactional
    public boolean submitAnswer(String appToken, String questionId, String answer) {
        Student s = studentRepo.lockByAppToken(appToken).orElseThrow(() -> new NotFoundException("This app link is not valid."));
        if (s.getStage() != OnboardingStage.IN_APP_ONBOARDING) {
            throw new IllegalStateException("Onboarding questions are not active for this student.");
        }
        Map<String, String> answers = questions.parseAnswers(s.getOnboardingAnswersJson());
        String err = questions.validateAnswer(answers, questionId, answer);
        if (err != null) {
            throw new IllegalArgumentException(err);
        }
        answers.put(questionId, answer);
        var progress = questions.evaluate(answers);
        s.setOnboardingAnswersJson(questions.toJson(progress.effectiveAnswers())); // stale/hidden answers are dropped

        if (progress.next().isEmpty()) {
            jobs.cancelPending(s.getId()); // stop the abandoned-questions reminders
            moveTo(s, OnboardingStage.ACTIVE);
            jobs.scheduleDailyCheck(s);
            String msg = s.getStudentName() + " finished in-app onboarding and is now active on Alcovia.";
            dispatcher.toParent(s, "ONBOARDED", "onboarded:" + s.getId(), msg, Mode.SCHEDULED);
            dispatcher.toCro(s, "ONBOARDED", "onboarded:" + s.getId(), msg, Mode.SCHEDULED);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ Admin operations

    @Transactional
    public boolean togglePause(UUID id) {
        Student s = studentRepo.lockById(id).orElseThrow(() -> new NotFoundException("Student not found."));
        s.setAutomationPaused(!s.isAutomationPaused());
        return s.isAutomationPaused();
    }

    /** Manual override: re-sends the message for the student's current step, even if paused or in quiet hours. */
    @Transactional
    public String manualResend(UUID id) {
        Student s = studentRepo.lockById(id).orElseThrow(() -> new NotFoundException("Student not found."));
        String tag = "manual:" + UUID.randomUUID();
        switch (s.getStage()) {
            case PARENT_LINK_SENT -> {
                sendParentLink(s, Mode.OVERRIDE, tag);
                restartReminders(s, JobScheduler.PARENT_FORM_REMINDER);
                return "Parent onboarding link re-sent to " + s.getParentName() + ".";
            }
            case APP_LINK_SENT -> {
                sendApk(s, Mode.OVERRIDE, tag);
                restartReminders(s, JobScheduler.APP_INSTALL_REMINDER);
                return "App download link re-sent.";
            }
            case IN_APP_ONBOARDING -> {
                dispatcher.toStudent(s, "REMINDER", "manual:" + UUID.randomUUID(),
                        "Hi " + s.getStudentName() + ", finish your Alcovia setup: " + links.studentAppLink(s), Mode.OVERRIDE);
                restartReminders(s, JobScheduler.QUESTIONS_REMINDER);
                return "Reminder sent to the student to finish in-app onboarding.";
            }
            case ACTIVE -> {
                Map<String, Object> v = vars(s);
                v.put("link", links.studentAppLink(s));
                dispatcher.toStudent(s, "NUDGE", "manual:" + UUID.randomUUID(),
                        Templates.render(clock.getConfig().getStudentNudgeTemplate(), v), Mode.OVERRIDE);
                return "Nudge sent to the student.";
            }
            default -> throw new IllegalStateException("Nothing to resend at stage " + s.getStage() + ".");
        }
    }

    /** After a CRO has been escalated, a manual resend restarts the reminder cycle with a fresh counter. */
    private void restartReminders(Student s, String jobType) {
        if (s.isEscalated()) {
            s.setEscalated(false);
            s.setReminderCount(0);
            s.setAutomationCycle(s.getAutomationCycle() + 1);
            jobs.cancelPending(s.getId());
            jobs.scheduleReminder(s, jobType, 1);
        }
    }

    @Transactional
    public void updateContacts(UUID id, String rawPhone, String rawEmail) {
        Student s = studentRepo.lockById(id).orElseThrow(() -> new NotFoundException("Student not found."));
        s.setParentPhone(validPhone(rawPhone));
        s.setParentEmail(validEmail(rawEmail));
    }

    private static String validPhone(String raw) {
        String phone = Validators.normalizePhone(raw);
        if (phone == null) throw new IllegalArgumentException("Parent phone is invalid: use 10-15 digits, optional leading +.");
        return phone;
    }

    private static String validEmail(String raw) {
        String email = Validators.normalizeEmail(raw);
        if (email == null) throw new IllegalArgumentException("Parent email is invalid.");
        return email;
    }

    @Transactional
    public void acknowledge(UUID notificationId) {
        NotificationLog n = logRepo.findById(notificationId).orElseThrow(() -> new NotFoundException("Notification not found."));
        n.setAcknowledged(true);
    }

    /** Ops fixed the cause (e.g. corrected the number): put an UNDELIVERED message back in the queue. */
    @Transactional
    public void retryNotification(UUID notificationId) {
        NotificationLog n = logRepo.findById(notificationId).orElseThrow(() -> new NotFoundException("Notification not found."));
        if (!"UNDELIVERED".equals(n.getStatus())) {
            throw new IllegalStateException("Only undelivered messages can be retried.");
        }
        Student s = studentRepo.findById(n.getStudentId()).orElse(null);
        if (s != null && "PARENT".equals(n.getRecipientRole())) { // pick up a corrected contact
            n.setRecipientAddress(n.getChannel().equals("EMAIL") ? s.getParentEmail() : s.getParentPhone());
        }
        n.setStatus("QUEUED");
        n.setAttempts(0);
        n.setErrorMessage(null);
        n.setFailureCode(null);
        n.setAcknowledged(false);
        n.setDeliveryMode("OVERRIDE");
        n.setNextAttemptAt(clock.now());
    }

    private void moveTo(Student s, OnboardingStage stage) {
        s.setStage(stage);
        s.setStageEnteredAt(clock.now());
        s.setReminderCount(0);
        s.setEscalated(false);
        s.setAutomationCycle(s.getAutomationCycle() + 1);
    }
}
