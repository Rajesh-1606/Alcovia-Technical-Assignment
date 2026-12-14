package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.config.QuietHoursService;
import com.alcovia.engine.model.ScheduledJob;
import com.alcovia.engine.model.Student;
import com.alcovia.engine.repository.ScheduledJobRepository;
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
 * Runs due jobs (reminders, daily checks). The jobs table is the only scheduler state, so a restart loses
 * nothing: pending jobs are simply still pending. Each job runs in its own transaction together with the
 * outbox rows and next job it creates, and is claimed with FOR UPDATE SKIP LOCKED.
 */
@Service
public class JobProcessor {

    private static final Logger log = LoggerFactory.getLogger(JobProcessor.class);
    private static final int MAX_JOB_ATTEMPTS = 3;

    private final ScheduledJobRepository jobRepo;
    private final StudentRepository studentRepo;
    private final OnboardingService onboarding;
    private final EngagementService engagement;
    private final ClockService clock;
    private final QuietHoursService quiet;
    private final TransactionTemplate tx;

    public JobProcessor(ScheduledJobRepository jobRepo, StudentRepository studentRepo, OnboardingService onboarding,
                        EngagementService engagement, ClockService clock, QuietHoursService quiet,
                        PlatformTransactionManager tm) {
        this.jobRepo = jobRepo;
        this.studentRepo = studentRepo;
        this.onboarding = onboarding;
        this.engagement = engagement;
        this.clock = clock;
        this.quiet = quiet;
        this.tx = new TransactionTemplate(tm);
    }

    @Scheduled(fixedDelay = 5000)
    public void tick() {
        try {
            processDueJobs();
        } catch (Exception e) {
            log.error("Job tick failed (will retry on next tick)", e);
        }
    }

    /** @return number of jobs that actually ran. */
    public int processDueJobs() {
        List<ScheduledJob> due = jobRepo.findTop50ByStatusAndRunAtLessThanEqualOrderByRunAtAsc("PENDING", clock.now());
        int ran = 0;
        for (ScheduledJob j : due) {
            UUID id = j.getId();
            try {
                if (Boolean.TRUE.equals(tx.execute(st -> runOne(id)))) {
                    ran++;
                }
            } catch (Exception e) {
                log.error("Job {} failed", id, e);
                tx.executeWithoutResult(st -> recordFailure(id, e));
            }
        }
        return ran;
    }

    private boolean runOne(UUID id) {
        ScheduledJob job = jobRepo.lockPending(id).orElse(null);
        if (job == null) {
            return false; // already handled by another worker
        }
        Instant now = clock.now();
        if (job.getRunAt().isAfter(now)) {
            return false;
        }
        Student s = studentRepo.findById(job.getStudentId()).orElse(null);
        if (s == null) {
            job.setStatus("CANCELLED");
            return false;
        }
        if (s.isAutomationPaused()) {
            return false; // stays pending; resumes when the admin resumes automation
        }
        Instant allowed = quiet.adjustForQuietHours(now);
        if (allowed.isAfter(now)) {
            job.setRunAt(allowed); // quiet hours: move to the end of the window, never skip, never send at night
            return false;
        }
        switch (job.getJobType()) {
            case JobScheduler.PARENT_FORM_REMINDER, JobScheduler.APP_INSTALL_REMINDER, JobScheduler.QUESTIONS_REMINDER -> onboarding.processReminder(job, s);
            case JobScheduler.DAILY_LOG_CHECK -> engagement.processDailyCheck(job, s);
            default -> throw new IllegalStateException("Unknown job type " + job.getJobType());
        }
        if ("PENDING".equals(job.getStatus())) {
            job.setStatus("COMPLETED");
        }
        return true;
    }

    private void recordFailure(UUID id, Exception e) {
        ScheduledJob job = jobRepo.findById(id).orElse(null);
        if (job == null) {
            return;
        }
        job.setAttempts(job.getAttempts() + 1);
        job.setLastError(String.valueOf(e.getMessage()));
        if (job.getAttempts() >= MAX_JOB_ATTEMPTS) {
            job.setStatus("FAILED"); // surfaces in "Needs attention"
        } else {
            job.setRunAt(quiet.adjustForQuietHours(clock.now().plusSeconds(300)));
        }
    }
}
