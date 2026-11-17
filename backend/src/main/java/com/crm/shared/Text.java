package com.crm.shared;

/** Small input-cleaning helpers shared by the modules. */
public final class Text {

    private Text() {
    }

    /** Trims, and turns an empty or blank value into {@code null} so "no value" is stored one way only. */
    public static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public static String upper(String s) {
        String cleaned = clean(s);
        return cleaned == null ? null : cleaned.toUpperCase();
    }
}
