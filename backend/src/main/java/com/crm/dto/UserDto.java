package com.crm.dto;

import com.crm.domain.Role;
import com.crm.domain.User;
import java.time.Instant;

public record UserDto(Long id, String name, String email, Role role, String phone, boolean active, Instant createdAt) {

    public static UserDto of(User u) {
        return new UserDto(u.getId(), u.getName(), u.getEmail(), u.getRole(), u.getPhone(), u.isActive(), u.getCreatedAt());
    }
}
