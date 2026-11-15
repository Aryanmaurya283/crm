package com.crm.identity;

import java.util.EnumSet;
import java.util.Set;

/**
 * Mirrors the PostgreSQL enum {@code user_role}. Each role grants a fixed set of permissions;
 * code checks permissions, never role names, so roles can change without touching every check.
 */
public enum Role {

    /** Runs the CRM for the company: everything. */
    ADMIN(EnumSet.allOf(Permission.class)),

    /** Leads a team: sees and coaches their team's work. */
    MANAGER(EnumSet.of(Permission.VIEW_TEAM_RECORDS, Permission.REASSIGN_RECORDS, Permission.MANAGE_TARGETS,
            Permission.IMPORT_DATA, Permission.EXPORT_DATA, Permission.VIEW_TEAM_REPORTS)),

    /** A marketing / sales person: works their own records. Cannot bulk-export the database. */
    REP(EnumSet.of(Permission.IMPORT_DATA));

    private final Set<Permission> permissions;

    Role(Set<Permission> permissions) {
        this.permissions = permissions;
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public boolean can(Permission permission) {
        return permissions.contains(permission);
    }
}
