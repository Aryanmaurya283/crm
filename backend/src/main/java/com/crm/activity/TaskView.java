package com.crm.activity;

import java.time.Instant;

public record TaskView(
        long id,
        String title,
        String notes,
        Instant dueAt,
        Status status,
        Instant completedAt,
        long assigneeId,
        long createdBy,
        Long accountId,
        String accountName,
        Long contactId,
        String contactName,
        Long dealId,
        String dealTitle,
        Instant createdAt,
        Instant updatedAt,
        int version) {

    public enum Status { OPEN, OVERDUE, DONE }

    static TaskView of(Task t, Instant now, String accountName, String contactName, String dealTitle) {
        Status status = t.isDone() ? Status.DONE : t.getDueAt().isBefore(now) ? Status.OVERDUE : Status.OPEN;
        return new TaskView(t.getId(), t.getTitle(), t.getNotes(), t.getDueAt(), status, t.getCompletedAt(),
                t.getAssigneeId(), t.getCreatedBy(), t.getAccountId(), accountName, t.getContactId(), contactName,
                t.getDealId(), dealTitle, t.getCreatedAt(), t.getUpdatedAt(), t.getVersion());
    }
}
