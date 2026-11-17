package com.crm.sales.settings;

/** Mirrors the PostgreSQL enum {@code stage_kind}. Stage names are the customer's; the kind is what the code relies on. */
public enum StageKind {
    /** Still being worked (Lead, Prospect, ...). */
    OPEN,
    /** Closed won: the account becomes a client. */
    WON,
    /** Closed lost: needs a reason. */
    LOST
}
