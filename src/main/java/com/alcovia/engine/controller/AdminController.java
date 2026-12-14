package com.alcovia.engine.controller;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.config.QuietHoursService;
import com.alcovia.engine.model.NotificationLog;
import com.alcovia.engine.model.OnboardingStage;
import com.alcovia.engine.model.ScheduledJob;
import com.alcovia.engine.model.Student;
import com.alcovia.engine.model.SystemConfig;
import com.alcovia.engine.repository.NotificationLogRepository;
import com.alcovia.engine.repository.ScheduledJobRepository;
import com.alcovia.engine.repository.StudentRepository;
import com.alcovia.engine.repository.SystemConfigRepository;
import com.alcovia.engine.service.EngagementService;
import com.alcovia.engine.service.JobProcessor;
import com.alcovia.engine.service.NotFoundException;
import com.alcovia.engine.service.OnboardingService;
import com.alcovia.engine.service.OutboxWorker;
import com.alcovia.engine.service.QuestionDecisionService;
import com.alcovia.engine.util.UiHelper;
import com.alcovia.engine.util.Validators;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/admin")
public class AdminController {

    /** One line in the "Needs attention" list. */
    public record Attention(String type, String label, UUID studentId, String studentName, String detail,
                            UUID notificationId, boolean retryable) {}

    /** One row of the pipeline table. */
    public record Row(Student student, long stageHours, boolean stuck, Instant nextAction, long undelivered) {}

    private final StudentRepository studentRepo;
    private final NotificationLogRepository logRepo;
    private final ScheduledJobRepository jobRepo;
    private final SystemConfigRepository configRepo;
    private final OnboardingService onboarding;
    private final EngagementService engagement;
    private final ClockService clock;
    private final JobProcessor jobProcessor;
    private final OutboxWorker outbox;
    private final QuestionDecisionService questions;
    private final UiHelper ui;
    private final QuietHoursService quiet;

    public AdminController(StudentRepository studentRepo, NotificationLogRepository logRepo,
                           ScheduledJobRepository jobRepo, SystemConfigRepository configRepo,
                           OnboardingService onboarding, EngagementService engagement, ClockService clock,
                           JobProcessor jobProcessor, OutboxWorker outbox, QuestionDecisionService questions,
                           UiHelper ui, QuietHoursService quiet) {
        this.quiet = quiet;
        this.studentRepo = studentRepo;
        this.logRepo = logRepo;
        this.jobRepo = jobRepo;
        this.configRepo = configRepo;
        this.onboarding = onboarding;
        this.engagement = engagement;
        this.clock = clock;
        this.jobProcessor = jobProcessor;
        this.outbox = outbox;
        this.questions = questions;
        this.ui = ui;
    }

    @InitBinder("config")
    void configBinder(WebDataBinder binder) {
        binder.setDisallowedFields("id", "clockOffsetMinutes"); // never editable through the form
    }

    // ------------------------------------------------------------------ dashboard

    @GetMapping
    public String dashboard(Model model) {
        Instant now = clock.now();
        SystemConfig cfg = clock.getConfig();
        List<Student> students = studentRepo.findAllByOrderByCreatedAtDesc();

        Map<UUID, Instant> nextAction = new HashMap<>();
        List<ScheduledJob> pending = jobRepo.findByStatusOrderByRunAtAsc("PENDING");
        for (ScheduledJob j : pending) {
            nextAction.putIfAbsent(j.getStudentId(), j.getRunAt());
        }
        List<NotificationLog> undelivered = logRepo.findByStatusAndAcknowledgedFalseOrderByCreatedAtDesc("UNDELIVERED");
        Map<UUID, Long> undeliveredByStudent = new HashMap<>();
        for (NotificationLog n : undelivered) {
            undeliveredByStudent.merge(n.getStudentId(), 1L, Long::sum);
        }

        Map<OnboardingStage, Long> stageCounts = new EnumMap<>(OnboardingStage.class);
        for (OnboardingStage st : OnboardingStage.values()) {
            stageCounts.put(st, 0L);
        }
        List<Row> rows = new ArrayList<>();
        List<Attention> attention = new ArrayList<>();
        Map<UUID, String> names = new HashMap<>();
        for (Student s : students) {
            names.put(s.getId(), s.getStudentName());
            stageCounts.merge(s.getStage(), 1L, Long::sum);
            long hours = ui.hours(s.getStageEnteredAt(), now);
            boolean stuck = s.getStage() != OnboardingStage.ACTIVE && hours >= cfg.getStuckThresholdHours();
            rows.add(new Row(s, hours, stuck, nextAction.get(s.getId()), undeliveredByStudent.getOrDefault(s.getId(), 0L)));

            if (s.isEscalated()) {
                attention.add(new Attention("ESCALATED", "Escalated to CRO", s.getId(), s.getStudentName(),
                        "No response after " + cfg.getMaxRemindersBeforeEscalation() + " reminders at stage '"
                                + s.getStage().getLabel() + "'. " + s.getAssignedCro() + " must call "
                                + s.getParentName() + " (" + s.getParentPhone() + "). Use Resend to restart reminders.",
                        null, false));
            } else if (stuck) {
                attention.add(new Attention("STUCK", "Stuck", s.getId(), s.getStudentName(),
                        "In '" + s.getStage().getLabel() + "' for " + ui.duration(s.getStageEnteredAt(), now) + ".", null, false));
            }
            if (s.isInactivityEscalated()) {
                attention.add(new Attention("INACTIVE", "Inactive", s.getId(), s.getStudentName(),
                        s.getConsecutiveMissedLogs() + " days without a study log - CRO notified.", null, false));
            }
        }
        for (NotificationLog n : undelivered) {
            String label = switch (n.getFailureCode() == null ? "" : n.getFailureCode()) {
                case "INVALID_NUMBER" -> "Invalid number";
                case "EMAIL_BOUNCED" -> "Bounced email";
                default -> "Delivery failed";
            };
            attention.add(new Attention("UNDELIVERED", label, n.getStudentId(), names.getOrDefault(n.getStudentId(), "?"),
                    n.getRecipientRole() + " via " + n.getChannel() + " to " + n.getRecipientAddress() + ": " + n.getErrorMessage(),
                    n.getId(), true));
        }
        for (ScheduledJob j : jobRepo.findByStatusOrderByRunAtAsc("FAILED")) {
            attention.add(new Attention("JOB_FAILED", "Job failed", j.getStudentId(), names.getOrDefault(j.getStudentId(), "?"),
                    j.getJobType() + " failed " + j.getAttempts() + "x: " + j.getLastError(), null, false));
        }

        model.addAttribute("rows", rows);
        model.addAttribute("stageCounts", stageCounts);
        model.addAttribute("attention", attention);
        model.addAttribute("nowIst", ui.istFull(now));
        model.addAttribute("offsetMinutes", cfg.getClockOffsetMinutes());
        model.addAttribute("quietNow", quiet.isQuiet(now));
        model.addAttribute("quietStart", cfg.getQuietHoursStartHourIst());
        model.addAttribute("quietEnd", cfg.getQuietHoursEndHourIst());
        model.addAttribute("queued", logRepo.countByStatus("QUEUED"));
        model.addAttribute("pendingJobs", pending.size());
        model.addAttribute("nav", "dash");
        return "admin/dashboard";
    }

    // ------------------------------------------------------------------ Stage 1: grant trial

    @PostMapping("/trials")
    public String grantTrial(@RequestParam String studentName, @RequestParam String parentName,
                             @RequestParam String parentPhone, @RequestParam String parentEmail,
                             @RequestParam(required = false) String assignedCro, RedirectAttributes ra) {
        String phone = Validators.normalizePhone(parentPhone);
        String eventId = "TRIAL:" + (phone != null ? phone : parentPhone.trim()) + ":" + studentName.trim().toLowerCase();
        try {
            var r = onboarding.trigger(eventId, "TRIAL", studentName, parentName, parentPhone, parentEmail, assignedCro);
            outbox.processDue();
            if (r.created()) {
                ra.addFlashAttribute("ok", "Trial granted: " + r.student().getStudentName()
                        + " is now in the pipeline and the parent link was sent.");
            } else {
                ra.addFlashAttribute("warn", r.student().getStudentName()
                        + " already entered the pipeline with this parent phone - nothing was sent twice.");
            }
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("error", e.getMessage());
            Map<String, String> form = new HashMap<>();
            form.put("studentName", studentName);
            form.put("parentName", parentName);
            form.put("parentPhone", parentPhone);
            form.put("parentEmail", parentEmail);
            form.put("assignedCro", assignedCro);
            ra.addFlashAttribute("form", form);
        }
        return "redirect:/admin";
    }

    // ------------------------------------------------------------------ per-student actions

    @PostMapping("/students/{id}/toggle-pause")
    public String togglePause(@PathVariable UUID id, @RequestParam(required = false) String back, RedirectAttributes ra) {
        return act(ra, back, () -> onboarding.togglePause(id)
                ? "Automation paused: no reminders or nudges will go out for this student." : "Automation resumed.");
    }

    @PostMapping("/students/{id}/resend")
    public String resend(@PathVariable UUID id, @RequestParam(required = false) String back, RedirectAttributes ra) {
        return act(ra, back, () -> {
            String msg = onboarding.manualResend(id);
            outbox.processDue();
            return msg;
        });
    }

    @PostMapping("/students/{id}/missed-session")
    public String missedSession(@PathVariable UUID id, @RequestParam(required = false) String detail,
                                @RequestParam(required = false) String back, RedirectAttributes ra) {
        return act(ra, back, () -> {
            engagement.reportMissedSession(id, detail);
            outbox.processDue();
            return "Missed-session alert sent to student, parent and CRO (quiet hours respected).";
        });
    }

    @PostMapping("/students/{id}/contacts")
    public String updateContacts(@PathVariable UUID id, @RequestParam String parentPhone,
                                 @RequestParam String parentEmail, RedirectAttributes ra) {
        return act(ra, "/admin/students/" + id, () -> {
            onboarding.updateContacts(id, parentPhone, parentEmail);
            return "Parent contact details updated. Retry any undelivered messages or use Resend.";
        });
    }

    @GetMapping("/students/{id}")
    public String student(@PathVariable UUID id, Model model) {
        Student s = studentRepo.findById(id).orElseThrow(() -> new NotFoundException("Student not found."));
        Map<String, String> texts = new HashMap<>();
        try {
            questions.parseTree(clock.getConfig().getQuestionTreeJson()).forEach(q -> texts.put(q.id(), q.text()));
        } catch (RuntimeException ignored) {
            // an invalid tree must not break the student page
        }
        model.addAttribute("s", s);
        model.addAttribute("logs", logRepo.findByStudentIdOrderByCreatedAtDesc(id));
        model.addAttribute("jobs", jobRepo.findByStudentIdAndStatus(id, "PENDING"));
        model.addAttribute("answers", questions.parseAnswers(s.getOnboardingAnswersJson()));
        model.addAttribute("questionTexts", texts);
        model.addAttribute("nowIst", ui.istFull(clock.now()));
        model.addAttribute("nav", "dash");
        return "admin/student";
    }

    // ------------------------------------------------------------------ notifications

    @GetMapping("/notifications")
    public String notifications(@RequestParam(required = false) String status, Model model) {
        List<NotificationLog> logs = (status == null || status.isBlank())
                ? logRepo.findTop200ByOrderByCreatedAtDesc()
                : logRepo.findTop200ByStatusOrderByCreatedAtDesc(status.toUpperCase());
        Map<UUID, String> names = new HashMap<>();
        studentRepo.findAll().forEach(s -> names.put(s.getId(), s.getStudentName()));
        model.addAttribute("logs", logs);
        model.addAttribute("names", names);
        model.addAttribute("status", status == null ? "" : status.toUpperCase());
        model.addAttribute("statuses", List.of("QUEUED", "SENT", "FAILED", "UNDELIVERED"));
        model.addAttribute("nowIst", ui.istFull(clock.now()));
        model.addAttribute("nav", "outbox");
        return "admin/notifications";
    }

    @PostMapping("/notifications/{id}/ack")
    public String ack(@PathVariable UUID id, @RequestParam(required = false) String back, RedirectAttributes ra) {
        return act(ra, back, () -> {
            onboarding.acknowledge(id);
            return "Dismissed. The message stays in the history as UNDELIVERED.";
        });
    }

    @PostMapping("/notifications/{id}/retry")
    public String retry(@PathVariable UUID id, @RequestParam(required = false) String back, RedirectAttributes ra) {
        return act(ra, back, () -> {
            onboarding.retryNotification(id);
            outbox.processDue();
            return "Message re-queued and retried.";
        });
    }

    // ------------------------------------------------------------------ time machine

    @PostMapping("/clock/advance")
    public String advance(@RequestParam long minutes, RedirectAttributes ra) {
        if (minutes < 1 || minutes > 60 * 24 * 30) {
            ra.addFlashAttribute("error", "Choose between 1 minute and 30 days.");
            return "redirect:/admin";
        }
        clock.fastForwardMinutes(minutes);
        ra.addFlashAttribute("ok", "Clock advanced by " + minutes + " min. " + runEverything());
        return "redirect:/admin";
    }

    @PostMapping("/clock/jump-ist")
    public String jump(@RequestParam int hour, RedirectAttributes ra) {
        if (hour < 0 || hour > 23) {
            ra.addFlashAttribute("error", "Hour must be 0-23.");
            return "redirect:/admin";
        }
        clock.jumpToIstHour(hour);
        ra.addFlashAttribute("ok", "Jumped to the next " + String.format("%02d:00", hour) + " IST. " + runEverything());
        return "redirect:/admin";
    }

    @PostMapping("/clock/reset")
    public String resetClock(RedirectAttributes ra) {
        clock.resetClock();
        ra.addFlashAttribute("ok", "Clock reset to real time.");
        return "redirect:/admin";
    }

    @PostMapping("/jobs/run")
    public String runNow(RedirectAttributes ra) {
        ra.addFlashAttribute("ok", runEverything());
        return "redirect:/admin";
    }

    private String runEverything() {
        int jobs = jobProcessor.processDueJobs();
        int msgs = outbox.processDue();
        return "Ran " + jobs + " due job(s); outbox processed " + msgs + " message(s).";
    }

    // ------------------------------------------------------------------ configuration

    @GetMapping("/config")
    public String config(Model model) {
        if (!model.containsAttribute("config")) {
            model.addAttribute("config", clock.getConfig());
        }
        model.addAttribute("nav", "config");
        return "admin/config";
    }

    @PostMapping("/config")
    public String saveConfig(@Valid @ModelAttribute("config") SystemConfig form, BindingResult br,
                             Model model, RedirectAttributes ra) {
        if (form.getQuietHoursStartHourIst() == form.getQuietHoursEndHourIst()
                && !br.hasFieldErrors("quietHoursStartHourIst") && !br.hasFieldErrors("quietHoursEndHourIst")) {
            br.rejectValue("quietHoursEndHourIst", "same", "Quiet-hours start and end must differ.");
        }
        List<String> treeErrors = form.getQuestionTreeJson() == null ? List.of()
                : questions.validateTree(form.getQuestionTreeJson());
        if (!treeErrors.isEmpty()) {
            br.rejectValue("questionTreeJson", "tree", "The question tree has " + treeErrors.size() + " problem(s) - see below.");
        }
        if (br.hasErrors()) {
            model.addAttribute("treeErrors", treeErrors);
            model.addAttribute("nav", "config");
            model.addAttribute("error", "Configuration was NOT saved - please fix the highlighted fields.");
            return "admin/config";
        }
        SystemConfig persisted = clock.getConfig();
        BeanUtils.copyProperties(form, persisted, "id", "clockOffsetMinutes");
        configRepo.save(persisted);
        ra.addFlashAttribute("ok", "Configuration saved. It applies to every new reminder and message immediately.");
        return "redirect:/admin/config";
    }

    @PostMapping("/config/reset-questions")
    public String resetQuestions(RedirectAttributes ra) {
        SystemConfig cfg = clock.getConfig();
        cfg.setQuestionTreeJson(SystemConfig.DEFAULT_QUESTION_TREE);
        configRepo.save(cfg);
        ra.addFlashAttribute("ok", "Question tree reset to the default.");
        return "redirect:/admin/config";
    }

    // ------------------------------------------------------------------ helpers

    private String act(RedirectAttributes ra, String back, Supplier<String> action) {
        try {
            ra.addFlashAttribute("ok", action.get());
        } catch (IllegalArgumentException | IllegalStateException | NotFoundException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:" + safeBack(back);
    }

    private static String safeBack(String back) {
        return back != null && back.startsWith("/admin") && !back.startsWith("//") ? back : "/admin";
    }
}
