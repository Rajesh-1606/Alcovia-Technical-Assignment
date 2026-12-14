package com.alcovia.engine.controller;

import com.alcovia.engine.model.Student;
import com.alcovia.engine.service.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/** Parent-facing form (Stage 2/4) and the student-app simulator (Stage 4 -> 6). */
@Controller
public class PublicController {

    private final OnboardingService onboarding;
    private final EngagementService engagement;
    private final QuestionDecisionService questions;
    private final OutboxWorker outbox;

    public PublicController(OnboardingService onboarding, EngagementService engagement,
                            QuestionDecisionService questions, OutboxWorker outbox) {
        this.onboarding = onboarding;
        this.engagement = engagement;
        this.questions = questions;
        this.outbox = outbox;
    }

    @GetMapping("/")
    public String home() {
        return "redirect:/admin";
    }

    // ------------------------------------------------------------- parent form

    @GetMapping("/onboard/{token}")
    public String parentForm(@PathVariable String token, Model model) {
        var view = onboarding.inspect(token);
        model.addAttribute("token", token);
        model.addAttribute("view", view.state().name());
        model.addAttribute("student", view.student());
        return "parent/form";
    }

    @PostMapping("/onboard/{token}")
    public String submitParentForm(@PathVariable String token,
                                   @RequestParam(required = false) String studentPhone, Model model) {
        model.addAttribute("token", token);
        try {
            var result = onboarding.completeParentForm(token, studentPhone);
            outbox.processDue(); // the APK link goes out right now - no human, no polling
            model.addAttribute("view", result.alreadyDone() ? "DONE" : "SUBMITTED");
            model.addAttribute("student", result.student());
        } catch (OnboardingService.LinkExpiredException e) {
            var view = onboarding.inspect(token);
            model.addAttribute("view", "EXPIRED");
            model.addAttribute("student", view.student());
        } catch (IllegalArgumentException e) {
            var view = onboarding.inspect(token);
            model.addAttribute("view", view.state().name());
            model.addAttribute("student", view.student());
            model.addAttribute("error", e.getMessage());
            model.addAttribute("studentPhone", studentPhone);
        }
        return "parent/form";
    }

    @PostMapping("/onboard/{token}/renew")
    public String renewLink(@PathVariable String token, Model model) {
        model.addAttribute("token", token);
        try {
            onboarding.renewLink(token);
            outbox.processDue();
            model.addAttribute("view", "RENEWED");
        } catch (IllegalArgumentException e) {
            model.addAttribute("view", "INVALID");
            model.addAttribute("error", e.getMessage());
        }
        return "parent/form";
    }

    // ------------------------------------------------------------- student app simulator

    /** Tracked APK link from the SMS/WhatsApp message. */
    @GetMapping("/d/{appToken}")
    public String download(@PathVariable String appToken, Model model) {
        Student s = onboarding.recordDownload(appToken);
        model.addAttribute("view", "DOWNLOAD");
        model.addAttribute("student", s);
        return "student/app";
    }

    /** First launch of the app. This request IS the "installed + first login" signal. */
    @GetMapping("/app/{token}/login")
    public String login(@PathVariable String token, Model model) {
        try {
            onboarding.recordFirstLogin(token);
            outbox.processDue();
            return "redirect:/app/" + token;
        } catch (IllegalStateException e) {
            model.addAttribute("view", "BLOCKED");
            model.addAttribute("student", onboarding.byAppToken(token));
            model.addAttribute("error", e.getMessage());
            return "student/app";
        }
    }

    @GetMapping("/app/{token}")
    public String app(@PathVariable String token, Model model) {
        Student s = onboarding.byAppToken(token);
        model.addAttribute("student", s);
        Map<String, String> answers = questions.parseAnswers(s.getOnboardingAnswersJson());
        switch (s.getStage()) {
            case TRIGGERED, PARENT_LINK_SENT -> {
                model.addAttribute("view", "BLOCKED");
                model.addAttribute("error", "Your parent hasn't completed the onboarding form yet. Ask them to finish it first.");
            }
            case APP_LINK_SENT -> model.addAttribute("view", "WELCOME");
            case IN_APP_ONBOARDING -> {
                var progress = questions.evaluate(answers);
                model.addAttribute("view", "QUESTION");
                model.addAttribute("question", progress.next().orElse(null));
                model.addAttribute("step", progress.effectiveAnswers().size() + 1);
            }
            default -> model.addAttribute("view", "HOME");
        }
        return "student/app";
    }

    @PostMapping("/app/{token}/answer")
    public String answer(@PathVariable String token, @RequestParam String questionId,
                         @RequestParam(required = false) String answer, RedirectAttributes ra) {
        try {
            if (onboarding.submitAnswer(token, questionId, answer)) {
                outbox.processDue();
                ra.addFlashAttribute("ok", "You're all set - welcome to Alcovia!");
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/app/" + token;
    }

    @PostMapping("/app/{token}/log-study")
    public String logStudy(@PathVariable String token, RedirectAttributes ra) {
        try {
            engagement.logStudy(token);
            ra.addFlashAttribute("ok", "Study log saved. See you tomorrow!");
        } catch (IllegalStateException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/app/" + token;
    }
}
