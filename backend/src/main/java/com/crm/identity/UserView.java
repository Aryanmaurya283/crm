package com.crm.identity;

import java.time.Instant;

/** A user as the API returns it. Never includes the password hash or token version. */
public record UserView(
        long id,
        String name,
        String email,
        Role role,
        Long teamId,
        String phone,
        boolean active,
        Instant lastLoginAt,
        Instant createdAt,
        int version) {

    public static UserView of(User u) {
        return new UserView(u.getId(), u.getName(), u.getEmail(), u.getRole(), u.getTeamId(), u.getPhone(),
                u.isActive(), u.getLastLoginAt(), u.getCreatedAt(), u.getVersion());
    }
}
