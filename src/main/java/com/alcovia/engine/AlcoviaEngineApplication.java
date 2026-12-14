package com.alcovia.engine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Zero-touch student onboarding & engagement engine.
 * Scheduling is enabled in {@link com.alcovia.engine.config.SchedulingConfig} so tests can switch it off.
 */
@SpringBootApplication
public class AlcoviaEngineApplication {
    public static void main(String[] args) {
        SpringApplication.run(AlcoviaEngineApplication.class, args);
    }
}
