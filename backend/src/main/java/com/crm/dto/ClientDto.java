package com.crm.dto;

import com.crm.domain.Client;
import com.crm.domain.LeadSource;
import com.crm.domain.Stage;
import java.math.BigDecimal;
import java.time.Instant;

public record ClientDto(Long id, String name, String company, String email, String phone, String notes, Stage stage,
                        LeadSource source,
                        BigDecimal expectedValue, BigDecimal closedValue, Long ownerId, String ownerName,
                        Instant convertedAt, Instant createdAt, Instant updatedAt, long version) {

    public static ClientDto of(Client c) {
        return new ClientDto(c.getId(), c.getName(), c.getCompany(), c.getEmail(), c.getPhone(), c.getNotes(),
                c.getStage(), c.getSource(), c.getExpectedValue(), c.getClosedValue(), c.getOwner().getId(), c.getOwner().getName(),
                c.getConvertedAt(), c.getCreatedAt(), c.getUpdatedAt(), c.getVersion());
    }
}
