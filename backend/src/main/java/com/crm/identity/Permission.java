package com.crm.identity;

/** Fine-grained rights, granted through {@link Role}. Checked with {@code @PreAuthorize("hasAuthority('...')")}. */
public enum Permission {
    MANAGE_USERS,
    MANAGE_TEAMS,
    MANAGE_SETTINGS,
    MANAGE_TARGETS,
    VIEW_ALL_RECORDS,
    VIEW_TEAM_RECORDS,
    REASSIGN_RECORDS,
    IMPORT_DATA,
    EXPORT_DATA,
    VIEW_TEAM_REPORTS,
    VIEW_AUDIT_LOG
}
