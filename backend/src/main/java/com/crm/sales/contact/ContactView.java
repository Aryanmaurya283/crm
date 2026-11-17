package com.crm.sales.contact;

import java.time.Instant;

public record ContactView(
        long id,
        String firstName,
        String lastName,
        String fullName,
        String email,
        String phone,
        String jobTitle,
        Long accountId,
        String accountName,
        Integer sourceId,
        long ownerId,
        String notes,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        int version) {

    public static ContactView of(Contact c, String accountName) {
        return new ContactView(c.getId(), c.getFirstName(), c.getLastName(), c.fullName(), c.getEmail(), c.getPhone(),
                c.getJobTitle(), c.getAccountId(), accountName, c.getSourceId(), c.getOwnerId(), c.getNotes(),
                c.getCreatedAt(), c.getUpdatedAt(), c.getDeletedAt(), c.getVersion());
    }
}
