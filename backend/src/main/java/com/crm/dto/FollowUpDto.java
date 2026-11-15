package com.crm.dto;

import com.crm.domain.FollowUp;
import com.crm.domain.Stage;
import java.time.Instant;

public record FollowUpDto(Long id, Long clientId, String clientName, Stage clientStage, String title, Instant dueAt,
                          boolean done, boolean overdue, Instant completedAt, Long userId, String userName) {

    public static FollowUpDto of(FollowUp f) {
        boolean overdue = !f.isDone() && f.getDueAt().isBefore(Instant.now());
        return new FollowUpDto(f.getId(), f.getClient().getId(), f.getClient().getName(), f.getClient().getStage(),
                f.getTitle(), f.getDueAt(), f.isDone(), overdue, f.getCompletedAt(), f.getUser().getId(),
                f.getUser().getName());
    }
}
