package com.alcovia.engine;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.model.*;
import com.alcovia.engine.repository.*;
import com.alcovia.engine.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:enginetest;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "app.scheduling.enabled=false"})
class EngineFlowTest {

    @Autowired OnboardingService onboarding;
    @Autowired EngagementService engagement;
    @Autowired JobProcessor jobs;
    @Autowired OutboxWorker outbox;
    @Autowired ClockService clock;
    @Autowired QuestionDecisionService questions;
    @Autowired StudentRepository studentRepo;
    @Autowired NotificationLogRepository logRepo;
    @Autowired ScheduledJobRepository jobRepo;
    @Autowired SystemConfigRepository cfgRepo;

    @BeforeEach
    void startAtTenAmIst() {
        SystemConfig cfg = clock.getConfig();
        cfg.setMaxRemindersBeforeEscalation(6);
        cfgRepo.save(cfg);
        clock.resetClock();
        clock.jumpToIstHour(10);
    }

    private Student trigger(String id, String phone) {
        var r = onboarding.trigger(id, "PAYMENT", "Aarav " + id, "Rajesh", phone, "parent-" + id + "@example.com", "CRO-Priya");
        assertTrue(r.created());
        outbox.processDue();
        return studentRepo.findById(r.student().getId()).orElseThrow();
    }

    private Student reload(Student s) {
        return studentRepo.findById(s.getId()).orElseThrow();
    }

    private List<NotificationLog> logs(Student s, String kind) {
        return logRepo.findByStudentIdOrderByCreatedAtDesc(s.getId()).stream()
                .filter(l -> kind == null || l.getKind().equals(kind)).collect(Collectors.toList());
    }

    @Test
    void payment_to_active_with_quiet_hours_and_stage6() {
        Student s = trigger("full-1", "9876543210");
        assertEquals(OnboardingStage.PARENT_LINK_SENT, s.getStage());

        // Stage 2: parent gets WhatsApp + email, CRO is notified; every message was delivered.
        var linkMsgs = logs(s, "PARENT_LINK");
        assertEquals(2, linkMsgs.size());
        assertTrue(linkMsgs.stream().allMatch(l -> l.getStatus().equals("SENT")));
        assertTrue(linkMsgs.get(0).getMessageBody().contains("/onboard/" + s.getOnboardingToken()));
        assertEquals(1, logs(s, "CRO_NEW_STUDENT").size());

        // Idempotent trigger: a duplicate webhook/double click creates nothing new.
        long before = logRepo.count();
        var dup = onboarding.trigger("full-1", "PAYMENT", "Aarav full-1", "Rajesh", "9876543210", "parent-full-1@example.com", "CRO-Priya");
        assertFalse(dup.created());
        assertEquals(s.getId(), dup.student().getId());
        assertEquals(before, logRepo.count());

        // Stage 3 + quiet hours: reminder is due at ~2 PM but we are at 10 PM -> held until 8 AM next day.
        clock.jumpToIstHour(22);
        jobs.processDueJobs();
        outbox.processDue();
        assertTrue(logs(s, "REMINDER").isEmpty(), "no reminder may be sent at night");
        ScheduledJob pending = jobRepo.findByStudentIdAndStatus(s.getId(), "PENDING").get(0);
        assertEquals(8, pending.getRunAt().atZone(ClockService.IST).getHour(), "pushed to 8 AM IST");

        clock.jumpToIstHour(8);
        jobs.processDueJobs();
        outbox.processDue();
        List<NotificationLog> reminders = logs(s, "REMINDER");
        assertEquals(2, reminders.size(), "WhatsApp + email to the parent");
        assertTrue(reminders.get(0).getMessageBody().contains("/onboard/"), "reminders carry the link");
        assertEquals(1, logs(s, "CRO_REMINDER").size());
        assertEquals(1, reload(s).getReminderCount());
        assertEquals(1, jobRepo.findByStudentIdAndStatus(s.getId(), "PENDING").size(), "next reminder scheduled");

        // Stage 4: form submit -> app link to parent AND student immediately; reminders cancelled.
        var result = onboarding.completeParentForm(reload(s).getOnboardingToken(), "9123456789");
        assertFalse(result.alreadyDone());
        outbox.processDue();
        s = reload(s);
        assertEquals(OnboardingStage.APP_LINK_SENT, s.getStage());
        var appLinks = logs(s, "APP_LINK");
        assertTrue(appLinks.stream().anyMatch(l -> l.getRecipientRole().equals("STUDENT") && l.getChannel().equals("WHATSAPP")));
        assertTrue(appLinks.stream().anyMatch(l -> l.getRecipientRole().equals("PARENT") && l.getChannel().equals("EMAIL")));
        assertTrue(onboarding.completeParentForm(s.getOnboardingToken(), null).alreadyDone(), "double submit is harmless");
        assertEquals(2, logs(s, "APP_LINK").stream().filter(l -> l.getRecipientRole().equals("PARENT")).count());

        // First login = installed.
        onboarding.recordFirstLogin(s.getAppToken());
        s = reload(s);
        assertEquals(OnboardingStage.IN_APP_ONBOARDING, s.getStage());
        assertNotNull(s.getFirstLoginAt());

        // Stage 5: "No" to exam prep -> no exam questions, ever.
        assertEquals("q_exam", questions.getNextQuestion(java.util.Map.of()).orElseThrow().id());
        assertFalse(onboarding.submitAnswer(s.getAppToken(), "q_exam", "No"));
        var next = questions.getNextQuestion(questions.parseAnswers(reload(s).getOnboardingAnswersJson())).orElseThrow();
        assertEquals("q_business", next.id());
        Student fs = reload(s);
        assertThrows(IllegalArgumentException.class, () -> onboarding.submitAnswer(fs.getAppToken(), "q_exam_name", "JEE"),
                "a hidden question cannot be answered");
        assertFalse(onboarding.submitAnswer(s.getAppToken(), "q_business", "Yes"));
        assertFalse(onboarding.submitAnswer(s.getAppToken(), "q_business_stage", "Just an idea"));
        assertTrue(onboarding.submitAnswer(s.getAppToken(), "q_study_hours", "2 hours"));
        s = reload(s);
        assertEquals(OnboardingStage.ACTIVE, s.getStage());
        assertFalse(s.getOnboardingAnswersJson().contains("q_exam_name"));

        // Stage 6: no log -> student (day 1), + parent (day 2), + CRO once (day 3).
        for (int day = 1; day <= 3; day++) {
            clock.jumpToIstHour(18);
            jobs.processDueJobs();
            outbox.processDue();
        }
        s = reload(s);
        assertEquals(3, s.getConsecutiveMissedLogs());
        assertEquals(3, logs(s, "NUDGE").stream().filter(l -> l.getRecipientRole().equals("STUDENT") && l.getChannel().equals("PUSH")).count());
        assertEquals(2, logs(s, "NUDGE").stream().filter(l -> l.getRecipientRole().equals("PARENT") && l.getChannel().equals("EMAIL")).count());
        assertEquals(1, logs(s, "INACTIVITY").size());

        engagement.logStudy(s.getAppToken());
        assertEquals(0, reload(s).getConsecutiveMissedLogs());

        engagement.reportMissedSession(s.getId(), "Mentor 1:1");
        outbox.processDue();
        assertEquals(1, logs(s, "SESSION_MISSED").stream().filter(l -> l.getRecipientRole().equals("CRO")).count());
        assertTrue(logs(s, "SESSION_MISSED").stream().anyMatch(l -> l.getRecipientRole().equals("PARENT")));
    }

    @Test
    void invalid_number_fails_over_then_surfaces_as_undelivered() {
        Student s = trigger("fail-1", "9999999000");
        var phone = logs(s, "PARENT_LINK").stream().filter(l -> !l.getChannel().equals("EMAIL")).toList();
        assertEquals(2, phone.size(), "WhatsApp attempt + SMS fallback");
        assertTrue(phone.stream().anyMatch(l -> l.getChannel().equals("WHATSAPP") && l.getStatus().equals("FAILED")));
        assertTrue(phone.stream().anyMatch(l -> l.getChannel().equals("SMS") && l.getStatus().equals("UNDELIVERED")
                && "INVALID_NUMBER".equals(l.getFailureCode())));
        assertTrue(logs(s, "PARENT_LINK").stream().anyMatch(l -> l.getChannel().equals("EMAIL") && l.getStatus().equals("SENT")));
        assertTrue(logRepo.findByStatusAndAcknowledgedFalseOrderByCreatedAtDesc("UNDELIVERED").stream()
                .anyMatch(l -> l.getStudentId().equals(s.getId())), "visible in Needs attention");
    }

    @Test
    void transient_failure_is_retried_with_backoff_and_succeeds() {
        Student s = trigger("retry-1", "9876500111");
        NotificationLog wa = logs(s, "PARENT_LINK").stream().filter(l -> l.getChannel().equals("WHATSAPP")).findFirst().orElseThrow();
        assertEquals("QUEUED", wa.getStatus(), "first attempt failed, retry scheduled");
        assertEquals(1, wa.getAttempts());
        assertTrue(wa.getNextAttemptAt().isAfter(clock.now()));
        clock.fastForwardMinutes(10);
        outbox.processDue();
        wa = logRepo.findById(wa.getId()).orElseThrow();
        assertEquals("SENT", wa.getStatus());
        assertEquals(2, wa.getAttempts());
    }

    @Test
    void escalates_to_cro_after_max_reminders_and_stops() {
        SystemConfig cfg = clock.getConfig();
        cfg.setMaxRemindersBeforeEscalation(2);
        cfgRepo.save(cfg);
        Student s = trigger("esc-1", "9876543299");
        for (int i = 0; i < 2; i++) {
            clock.fastForwardMinutes(240);
            jobs.processDueJobs();
            outbox.processDue();
        }
        s = reload(s);
        assertTrue(s.isEscalated());
        assertEquals(OnboardingStage.PARENT_LINK_SENT, s.getStage(), "stage stays truthful");
        assertEquals(1, logs(s, "ESCALATION").size());
        assertTrue(jobRepo.findByStudentIdAndStatus(s.getId(), "PENDING").isEmpty(), "no more automatic reminders");
        // Manual resend restarts the cycle.
        onboarding.manualResend(s.getId());
        s = reload(s);
        assertFalse(s.isEscalated());
        assertEquals(1, jobRepo.findByStudentIdAndStatus(s.getId(), "PENDING").size());
    }

    @Test
    void abandoned_questions_are_reminded_with_quiet_hours_and_stop_on_completion() {
        Student s = trigger("quest-1", "9876543266");
        onboarding.completeParentForm(s.getOnboardingToken(), null);
        onboarding.recordFirstLogin(s.getAppToken());
        outbox.processDue();

        // Reminder is scheduled, student does not answer: 10 PM -> held, 8 AM -> sent to the student + CRO.
        assertEquals(1, jobRepo.findByStudentIdAndStatus(s.getId(), "PENDING").size());
        clock.jumpToIstHour(22);
        jobs.processDueJobs();
        outbox.processDue();
        assertTrue(logs(s, "REMINDER").isEmpty(), "nothing at night");
        clock.jumpToIstHour(8);
        jobs.processDueJobs();
        outbox.processDue();
        assertTrue(logs(s, "REMINDER").stream().anyMatch(l -> l.getRecipientRole().equals("STUDENT") && l.getChannel().equals("PUSH")
                && l.getMessageBody().contains("/app/" + s.getAppToken())));
        assertEquals(1, logs(s, "CRO_REMINDER").size());
        assertEquals(1, reload(s).getReminderCount());

        // Finishing the questions cancels the follow-ups.
        onboarding.submitAnswer(s.getAppToken(), "q_exam", "No");
        onboarding.submitAnswer(s.getAppToken(), "q_business", "No");
        onboarding.submitAnswer(s.getAppToken(), "q_business_interest", "Not now");
        assertTrue(onboarding.submitAnswer(s.getAppToken(), "q_study_hours", "1 hour"));
        assertTrue(jobRepo.findByStudentIdAndStatus(s.getId(), "PENDING").stream()
                .noneMatch(j -> j.getJobType().equals(JobScheduler.QUESTIONS_REMINDER)));
    }

    @Test
    void paused_students_get_no_reminders_until_resumed() {
        Student s = trigger("pause-1", "9876543288");
        onboarding.togglePause(s.getId());
        clock.fastForwardMinutes(300);
        jobs.processDueJobs();
        outbox.processDue();
        assertTrue(logs(s, "REMINDER").isEmpty(), "paused: nothing sent");
        onboarding.togglePause(s.getId());
        jobs.processDueJobs();
        outbox.processDue();
        assertFalse(logs(s, "REMINDER").isEmpty(), "resumed: the held reminder goes out");
    }

    @Test
    void concurrent_duplicate_triggers_create_exactly_one_student() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return onboarding.trigger("race-1", "PAYMENT", "Race Kid", "Parent", "9876543277",
                        "race@example.com", "CRO-Priya").created();
            }));
        }
        go.countDown();
        int created = 0;
        for (Future<Boolean> f : results) {
            if (f.get(30, TimeUnit.SECONDS)) created++;
        }
        pool.shutdown();
        assertEquals(1, created);
        outbox.processDue();
        UUID id = studentRepo.findByExternalEventId("race-1").orElseThrow().getId();
        assertEquals(2, logRepo.findByStudentIdOrderByCreatedAtDesc(id).stream().filter(l -> l.getKind().equals("PARENT_LINK")).count(),
                "the parent got the link once (WhatsApp + email), not eight times");
    }

    @Test
    void invalid_input_is_rejected_with_clear_messages() {
        var e1 = assertThrows(IllegalArgumentException.class, () -> onboarding.trigger("bad-1", "TRIAL", "A", "B", "123", "a@b.com", null));
        assertTrue(e1.getMessage().contains("phone"));
        var e2 = assertThrows(IllegalArgumentException.class, () -> onboarding.trigger("bad-2", "TRIAL", "A", "B", "9876543210", "nope", null));
        assertTrue(e2.getMessage().contains("email"));
        assertTrue(studentRepo.findByExternalEventId("bad-1").isEmpty());
    }

    @Test
    void question_tree_validation_catches_bad_trees() {
        assertFalse(questions.validateTree("not json").isEmpty());
        assertFalse(questions.validateTree("[]").isEmpty());
        assertFalse(questions.validateTree("[{\"id\":\"a\",\"text\":\"t\",\"options\":[\"x\",\"y\"],\"showIf\":{\"questionId\":\"later\",\"equals\":\"x\"}}]").isEmpty());
        assertTrue(questions.validateTree(SystemConfig.DEFAULT_QUESTION_TREE).isEmpty());
    }

    @Test
    void hidden_dependencies_hide_transitively() {
        String tree = """
            [{"id":"a","text":"A","options":["Yes","No"]},
             {"id":"b","text":"B","options":["Yes","No"],"showIf":{"questionId":"a","equals":"Yes"}},
             {"id":"c","text":"C","options":["x","y"],"showIf":{"questionId":"b","equals":"Yes"}},
             {"id":"d","text":"D","options":["x","y"]}]""";
        SystemConfig cfg = clock.getConfig();
        String original = cfg.getQuestionTreeJson();
        cfg.setQuestionTreeJson(tree);
        cfgRepo.save(cfg);
        try {
            // Stale answers for b/c exist, but a=No hides b, which hides c.
            var p = questions.evaluate(java.util.Map.of("a", "No", "b", "Yes", "c", "x"));
            assertEquals("d", p.next().orElseThrow().id());
            assertEquals(java.util.Map.of("a", "No"), p.effectiveAnswers());
        } finally {
            cfg = clock.getConfig();
            cfg.setQuestionTreeJson(original);
            cfgRepo.save(cfg);
        }
    }
}
