package com.crm.sales.account;

import java.time.Instant;

public record AccountView(
        long id,
        String name,
        String domain,
        String industry,
        String phone,
        String website,
        String city,
        String country,
        Integer sourceId,
        long ownerId,
        Instant customerSince,
        String notes,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        int version) {

    public static AccountView of(Account a) {
        return new AccountView(a.getId(), a.getName(), a.getDomain(), a.getIndustry(), a.getPhone(), a.getWebsite(),
                a.getCity(), a.getCountry(), a.getSourceId(), a.getOwnerId(), a.getCustomerSince(), a.getNotes(),
                a.getCreatedAt(), a.getUpdatedAt(), a.getDeletedAt(), a.getVersion());
    }
}
