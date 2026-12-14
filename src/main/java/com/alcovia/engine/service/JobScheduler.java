package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.config.QuietHoursService;
import com.alcovia.engine.model.ScheduledJob;
import com.alcovia.engine.model.Student;
import com.alcovia.engine.repository.ScheduledJobRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Creates durable jobs. The idempotency key is unique in the DB, so a job can never be created twice. */
@Service
public class JobScheduler {

    public static final String PARENT_FORM_REMINDER = "PARENT_FORM_REMINDER";
    public static final String APP_INSTALL_REMINDER = "APP_INSTALL_REMINDER";
    public static final String QUESTIONS_REMINDER = "QUESTIONS_REMINDER";
    public static final String DAILY_LOG_CHECK = "DAILY_LOG_CHECK";

    private final ScheduledJobRepository jobRepo;
    private final ClockService clock;
    private final QuietHoursService quiet;

    public JobScheduler(ScheduledJobRepository jobRepo, ClockService clock, QuietHoursService quiet) {
        this.jobRepo = jobRepo;
        this.clock = clock;
        this.quiet = quiet;
    }

    /** Next reminder: now + interval, pushed to the end of quiet hours if it lands inside them. */
    public void scheduleReminder(Student s, String jobType, int sequence) {
        Instant raw = clock.now().plus(clock.getConfig().getReminderIntervalHours(), ChronoUnit.HOURS);
        create(s.getId(), jobType, jobType + ":" + s.getId() + ":" + s.getAutomationCycle() + ":" + sequence,
                quiet.adjustForQuietHours(raw));
    }

    /** Next daily log check at the configured IST hour (key = the IST date it is meant for). */
    public void scheduleDailyCheck(Student s) {
        Instant runAt = clock.nextIstHour(clock.now(), clock.getConfig().getDailyLogCheckHourIst());
        String day = runAt.atZone(ClockService.IST).toLocalDate().toString();
        create(s.getId(), DAILY_LOG_CHECK, DAILY_LOG_CHECK + ":" + s.getId() + ":" + day,
                quiet.adjustForQuietHours(runAt));
    }

    public void cancelPending(UUID studentId) {
        for (ScheduledJob j : jobRepo.findByStudentIdAndStatus(studentId, "PENDING")) {
            j.setStatus("CANCELLED");
        }
    }

    private void create(UUID studentId, String type, String key, Instant runAt) {
        if (jobRepo.existsByIdempotencyKey(key)) {
            return;
        }
        ScheduledJob job = new ScheduledJob();
        job.setStudentId(studentId);
        job.setJobType(type);
        job.setIdempotencyKey(key);
        job.setRunAt(runAt);
        job.setStatus("PENDING");
        jobRepo.save(job);
    }
}
