package com.crm.dto;

import com.crm.domain.Activity;
import com.crm.domain.ActivityType;
import java.time.Instant;

public record ActivityDto(Long id, Long clientId, ActivityType type, String description, Instant occurredAt,
                          Long userId, String userName, Instant createdAt) {

    public static ActivityDto of(Activity a) {
        return new ActivityDto(a.getId(), a.getClient().getId(), a.getType(), a.getDescription(), a.getOccurredAt(),
                a.getUser().getId(), a.getUser().getName(), a.getCreatedAt());
    }
}
