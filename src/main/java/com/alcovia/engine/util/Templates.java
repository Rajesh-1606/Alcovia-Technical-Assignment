package com.alcovia.engine.util;

import java.util.Map;

/** Tiny {placeholder} renderer for admin-editable message templates. Unknown placeholders are left as-is. */
public final class Templates {

    private Templates() {
    }

    public static String render(String template, Map<String, ?> vars) {
        String out = template == null ? "" : template;
        for (Map.Entry<String, ?> e : vars.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", e.getValue() == null ? "" : String.valueOf(e.getValue()));
        }
        return out;
    }
}
