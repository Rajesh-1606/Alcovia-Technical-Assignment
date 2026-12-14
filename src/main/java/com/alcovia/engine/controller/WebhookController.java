package com.alcovia.engine.controller;

import com.alcovia.engine.service.OnboardingService;
import com.alcovia.engine.service.OnboardingService.TriggerResult;
import com.alcovia.engine.service.OutboxWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stage 1 (payment path). Accepts either a simple JSON body:
 * {"paymentId","studentName","parentName","parentPhone","parentEmail","assignedCro"}
 * or a Razorpay "payment.captured" event (fields read from payload.payment.entity / its notes).
 * Duplicate deliveries return 200 with duplicate=true so the gateway stops retrying.
 */
@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final OnboardingService onboarding;
    private final OutboxWorker outbox;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String secret;
    private final boolean demoMode;

    public WebhookController(OnboardingService onboarding, OutboxWorker outbox,
                             @Value("${app.webhook-secret:}") String secret,
                             @Value("${app.demo-mode:false}") boolean demoMode) {
        this.onboarding = onboarding;
        this.outbox = outbox;
        this.secret = secret;
        this.demoMode = demoMode;
    }

    @PostMapping("/payment")
    public ResponseEntity<Map<String, Object>> payment(@RequestBody String raw,
                                                       @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature) {
        if (!secret.isBlank() && !validSignature(raw, signature)) {
            return error(HttpStatus.UNAUTHORIZED, "Invalid webhook signature.");
        }
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (Exception e) {
            return error(HttpStatus.BAD_REQUEST, "Body must be valid JSON.");
        }
        if (root == null || !root.isObject()) {
            return error(HttpStatus.BAD_REQUEST, "Body must be a JSON object.");
        }

        JsonNode entity = root.at("/payload/payment/entity");
        String paymentId, studentName, parentName, parentPhone, parentEmail, cro;
        if (!entity.isMissingNode()) { // Razorpay event shape
            String event = root.path("event").asText("");
            if (!event.equals("payment.captured")) {
                return ResponseEntity.ok(Map.of("ignored", true, "reason", "Event '" + event + "' is not payment.captured"));
            }
            JsonNode notes = entity.path("notes");
            paymentId = entity.path("id").asText(null);
            studentName = notes.path("studentName").asText(null);
            parentName = notes.path("parentName").asText(null);
            parentPhone = notes.path("parentPhone").asText(entity.path("contact").asText(null));
            parentEmail = notes.path("parentEmail").asText(entity.path("email").asText(null));
            cro = notes.path("assignedCro").asText(null);
        } else {
            paymentId = root.path("paymentId").asText(null);
            studentName = root.path("studentName").asText(null);
            parentName = root.path("parentName").asText(null);
            parentPhone = root.path("parentPhone").asText(null);
            parentEmail = root.path("parentEmail").asText(null);
            cro = root.path("assignedCro").asText(null);
        }

        try {
            TriggerResult r = onboarding.trigger("PAY:" + (paymentId == null ? "" : paymentId.trim()), "PAYMENT",
                    studentName, parentName, parentPhone, parentEmail, cro);
            outbox.processDue();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("studentId", r.student().getId());
            body.put("stage", r.student().getStage());
            body.put("duplicate", !r.created());
            if (demoMode) {
                body.put("parentFormToken", r.student().getOnboardingToken()); // convenience for curl demos only
                body.put("appToken", r.student().getAppToken());
            }
            return ResponseEntity.ok(body);
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private boolean validSignature(String raw, String signature) {
        if (signature == null) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            StringBuilder hex = new StringBuilder();
            for (byte b : mac.doFinal(raw.getBytes(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", b));
            }
            return MessageDigest.isEqual(hex.toString().getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
