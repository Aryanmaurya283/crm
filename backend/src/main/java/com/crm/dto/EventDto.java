package com.crm.dto;

import com.crm.domain.Event;
import com.crm.domain.EventType;
import java.time.Instant;

public record EventDto(Long id, EventType type, String message, Long actorId, String actorName,
                       Long clientId, String clientName, Instant createdAt) {

    public static EventDto of(Event e) {
        return new EventDto(e.getId(), e.getType(), e.getMessage(), e.getActor().getId(), e.getActor().getName(),
                e.getClient() == null ? null : e.getClient().getId(), e.getClientName(), e.getCreatedAt());
    }
}
