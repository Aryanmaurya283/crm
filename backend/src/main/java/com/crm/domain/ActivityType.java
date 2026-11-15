package com.crm.domain;

public enum ActivityType {
    CALL("a call"), MEETING("a meeting"), EMAIL("an email"), NOTE("a note");

    private final String label;

    ActivityType(String label) { this.label = label; }

    /** With its article, e.g. "an email". */
    public String label() { return label; }
}
