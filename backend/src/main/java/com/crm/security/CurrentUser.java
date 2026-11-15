package com.crm.security;

import com.crm.domain.Role;
import com.crm.domain.User;

/** The authenticated principal, available in controllers via {@code @AuthenticationPrincipal}. */
public record CurrentUser(Long id, String name, Role role) {

    public static CurrentUser of(User user) {
        return new CurrentUser(user.getId(), user.getName(), user.getRole());
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
