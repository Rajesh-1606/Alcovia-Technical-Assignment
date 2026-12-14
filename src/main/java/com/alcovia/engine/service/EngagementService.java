package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.model.OnboardingStage;
import com.alcovia.engine.model.ScheduledJob;
import com.alcovia.engine.model.Student;
import com.alcovia.engine.model.SystemConfig;
import com.alcovia.engine.repository.StudentRepository;
import com.alcovia.engine.service.NotificationDispatcher.Mode;
import com.alcovia.engine.util.Templates;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Stage 6: ongoing monitoring. Escalation ladder for a missing daily study log:
 * day 1 -> nudge the student; day N (parentNudgeAfterMissedDays) -> also nudge the parent;
 * day M (inactivityEscalationDays) -> one escalation to the CRO with context. A submitted log resets everything.
 */
@Service
public class EngagementService {

    private final StudentRepository studentRepo;
    private final NotificationDispatcher dispatcher;
    private final JobScheduler jobs;
    private final ClockService clock;
    private final LinkService links;

    public EngagementService(StudentRepository studentRepo, NotificationDispatcher dispatcher, JobScheduler jobs,
                             ClockService clock, LinkService links) {
        this.studentRepo = studentRepo;
        this.dispatcher = dispatcher;
        this.jobs = jobs;
        this.clock = clock;
        this.links = links;
    }

    /** The student submits today's study log (from the app). */
    @Transactional
    public void logStudy(String appToken) {
        Student s = studentRepo.lockByAppToken(appToken).orElseThrow(() -> new NotFoundException("This app link is not valid."));
        if (s.getStage() != OnboardingStage.ACTIVE) {
            throw new IllegalStateException("Study logs open once in-app onboarding is complete.");
        }
        s.setLastStudyLogAt(clock.now());
        s.setConsecutiveMissedLogs(0);
        s.setInactivityEscalated(false);
    }

    /** Daily job: runs at dailyLogCheckHourIst (quiet-hours adjusted). */
    public void processDailyCheck(ScheduledJob job, Student s) {
        if (s.getStage() != OnboardingStage.ACTIVE) {
            job.setStatus("CANCELLED");
            return;
        }
        SystemConfig cfg = clock.getConfig();
        LocalDate today = clock.nowIst().toLocalDate();
        boolean loggedToday = s.getLastStudyLogAt() != null
                && s.getLastStudyLogAt().atZone(ClockService.IST).toLocalDate().equals(today);

        if (loggedToday) {
            s.setConsecutiveMissedLogs(0);
            s.setInactivityEscalated(false);
        } else {
            int missed = s.getConsecutiveMissedLogs() + 1;
            s.setConsecutiveMissedLogs(missed);

            Map<String, Object> v = new LinkedHashMap<>();
            v.put("studentName", s.getStudentName());
            v.put("parentName", s.getParentName());
            v.put("days", missed);
            v.put("link", links.studentAppLink(s));
            v.put("lastLog", s.getLastStudyLogAt() == null ? "never"
                    : DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH).format(s.getLastStudyLogAt().atZone(ClockService.IST)));
            String key = "dailylog:" + s.getId() + ":" + today;

            dispatcher.toStudent(s, "NUDGE", key, Templates.render(cfg.getStudentNudgeTemplate(), v), Mode.SCHEDULED);
            if (missed >= cfg.getParentNudgeAfterMissedDays()) {
                dispatcher.toParent(s, "NUDGE", key, Templates.render(cfg.getParentNudgeTemplate(), v), Mode.SCHEDULED);
            }
            if (missed >= cfg.getInactivityEscalationDays() && !s.isInactivityEscalated()) {
                s.setInactivityEscalated(true);
                dispatcher.toCro(s, "INACTIVITY", key, Templates.render(cfg.getCroInactivityTemplate(), v), Mode.SCHEDULED);
            }
        }
        jobs.scheduleDailyCheck(s);
    }

    /** A mentor session was missed (in production this comes from the scheduling system's webhook). */
    @Transactional
    public void reportMissedSession(UUID studentId, String detail) {
        Student s = studentRepo.lockById(studentId).orElseThrow(() -> new NotFoundException("Student not found."));
        if (s.getStage() != OnboardingStage.ACTIVE) {
            throw new IllegalStateException("Session alerts apply to ACTIVE students only (this one is at "
                    + s.getStage().getLabel() + ").");
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("studentName", s.getStudentName());
        v.put("detail", detail == null || detail.isBlank() ? "today" : detail.trim());
        String msg = Templates.render(clock.getConfig().getSessionMissedTemplate(), v);
        String key = "session:" + s.getId() + ":" + UUID.randomUUID();
        dispatcher.toStudent(s, "SESSION_MISSED", key, msg, Mode.SCHEDULED);
        dispatcher.toParent(s, "SESSION_MISSED", key, msg, Mode.SCHEDULED);
        dispatcher.toCro(s, "SESSION_MISSED", key, msg, Mode.SCHEDULED);
    }
}
