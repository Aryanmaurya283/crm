package com.crm.domain;

import java.util.Arrays;
import java.util.Optional;

public enum LeadSource {
    WEBSITE("Website"), REFERRAL("Referral"), WALK_IN("Walk-in"), COLD_CALL("Cold call"),
    SOCIAL_MEDIA("Social media"), EVENT("Event"), ADVERTISEMENT("Advertisement"), OTHER("Other");

    private final String label;

    LeadSource(String label) { this.label = label; }

    public String label() { return label; }

    /** Accepts "Walk-in", "walk in", "WALK_IN"… as typed in a spreadsheet. */
    public static Optional<LeadSource> parse(String text) {
        String key = text.trim().toUpperCase().replaceAll("[\\s-]+", "_");
        return Arrays.stream(values())
                .filter(s -> s.name().equals(key) || s.label.equalsIgnoreCase(text.trim()))
                .findFirst();
    }
}
