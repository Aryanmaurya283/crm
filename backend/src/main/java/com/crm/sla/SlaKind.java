package com.crm.sla;

/** Mirrors the PostgreSQL enum {@code sla_kind}. */
public enum SlaKind {
    /** After a deal enters the stage, someone must log a call, meeting, email or note on it. */
    RESPONSE,
    /** The deal must leave the stage. */
    STAGE_TIME;

    /** "first response within 2 working hours in Lead" */
    public String describe(int targetMinutes, String stage) {
        String limit = workingTime(targetMinutes);
        return switch (this) {
            case RESPONSE -> "first response within " + limit + " in " + stage;
            case STAGE_TIME -> "leave " + stage + " within " + limit;
        };
    }

    /** "45 working minutes", "2 working hours", "1 working hour 30 minutes". */
    public static String workingTime(int minutes) {
        int h = minutes / 60;
        int m = minutes % 60;
        if (h == 0) {
            return m + (m == 1 ? " working minute" : " working minutes");
        }
        String hours = h + (h == 1 ? " working hour" : " working hours");
        return m == 0 ? hours : hours + " " + m + (m == 1 ? " minute" : " minutes");
    }
}
