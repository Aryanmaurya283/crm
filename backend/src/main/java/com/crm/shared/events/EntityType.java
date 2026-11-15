package com.crm.shared.events;

/** What kind of record an event is about. Mirrors the PostgreSQL enum {@code entity_type}; add values with a migration first. */
public enum EntityType {
    TENANT,
    USER,
    TEAM,
    ACCOUNT,
    CONTACT,
    DEAL,
    ACTIVITY,
    TASK,
    TARGET,
    IMPORT
}
