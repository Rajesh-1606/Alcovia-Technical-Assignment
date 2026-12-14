package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.alcovia.engine.model.Student;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

/**
 * Builds the links we message out. Tokens are 192-bit random values (not guessable, not derived from
 * student data), the parent form token expires, and each token maps to exactly one student - so a link
 * can never reveal anyone else's data.
 */
@Service
public class LinkService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ClockService clock;
    private final String baseUrl;

    public LinkService(ClockService clock, @Value("${app.base-url:http://localhost:8080}") String baseUrl) {
        this.clock = clock;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public static String newToken() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** Returns the parent form link, rotating the token first if it has expired (so reminders always carry a working link). */
    public String parentFormLink(Student s) {
        ensureFreshToken(s, false);
        return baseUrl + "/onboard/" + s.getOnboardingToken();
    }

    public void ensureFreshToken(Student s, boolean forceRotate) {
        if (forceRotate || s.getOnboardingToken() == null || s.getTokenExpiresAt() == null
                || s.getTokenExpiresAt().isBefore(clock.now())) {
            s.setOnboardingToken(newToken());
            s.setTokenExpiresAt(clock.now().plus(clock.getConfig().getTokenExpiryHours(), ChronoUnit.HOURS));
        }
    }

    /** Tracked APK link: hitting it records a download, then leads to the (mock) APK. */
    public String apkLink(Student s) {
        return baseUrl + "/d/" + s.getAppToken();
    }

    public String studentAppLink(Student s) {
        return baseUrl + "/app/" + s.getAppToken();
    }
}
