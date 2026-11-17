package com.crm.activity;

import java.time.Instant;

public record ActivityView(
        long id,
        ActivityType type,
        String body,
        Instant occurredAt,
        Integer durationMin,
        long userId,
        Long accountId,
        String accountName,
        Long contactId,
        String contactName,
        Long dealId,
        String dealTitle,
        Instant createdAt,
        Instant updatedAt) {

    static ActivityView of(Activity a, String accountName, String contactName, String dealTitle) {
        return new ActivityView(a.getId(), a.getType(), a.getBody(), a.getOccurredAt(), a.getDurationMin(), a.getUserId(),
                a.getAccountId(), accountName, a.getContactId(), contactName, a.getDealId(), dealTitle,
                a.getCreatedAt(), a.getUpdatedAt());
    }
}
