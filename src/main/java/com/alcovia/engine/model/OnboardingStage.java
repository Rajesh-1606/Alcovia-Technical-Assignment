package com.alcovia.engine.model;

/**
 * Pipeline stages. "Escalated" is deliberately NOT a stage: it is a flag on the student, so the
 * stage always reflects where the student really is (see Student#escalated).
 */
public enum OnboardingStage {
    TRIGGERED("Triggered"),
    PARENT_LINK_SENT("Waiting for parent form"),
    APP_LINK_SENT("Waiting for app install / first login"),
    IN_APP_ONBOARDING("In-app onboarding questions"),
    ACTIVE("Active");

    private final String label;

    OnboardingStage(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
