package com.alcovia.engine.util;

import java.util.regex.Pattern;

public final class Validators {

    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{10,15}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private Validators() {
    }

    /** Strips spaces/dashes/brackets; returns null when the result is not a plausible phone number. */
    public static String normalizePhone(String raw) {
        if (raw == null) {
            return null;
        }
        String p = raw.replaceAll("[\\s\\-()]", "");
        return PHONE.matcher(p).matches() ? p : null;
    }

    public static String normalizeEmail(String raw) {
        if (raw == null) {
            return null;
        }
        String e = raw.trim().toLowerCase();
        return EMAIL.matcher(e).matches() ? e : null;
    }

    public static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
