package com.crm.identity.security;

import com.crm.identity.Permission;
import com.crm.identity.Role;

/** The authenticated user, available in controllers via {@code @AuthenticationPrincipal}. */
public record CurrentUser(long id, int tenantId, String name, Role role, Long teamId) {

    public boolean can(Permission permission) {
        return role.can(permission);
    }
}
