package com.crm.sales.deal;

import com.crm.sales.settings.PipelineStage;
import com.crm.sales.settings.StageKind;
import java.time.Instant;
import java.time.LocalDate;

/** A deal as the API returns it, with the names the list screens need so they do not fetch them one by one. */
public record DealView(
        long id,
        String title,
        long amountMinor,
        String currency,
        int stageId,
        StageKind status,
        Long accountId,
        String accountName,
        Long contactId,
        String contactName,
        Integer sourceId,
        long ownerId,
        LocalDate expectedClose,
        Instant stageChangedAt,
        Instant closedAt,
        Long closedBy,
        Integer lostReasonId,
        String lostNote,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        int version) {

    static DealView of(Deal d, PipelineStage stage, String accountName, String contactName) {
        return new DealView(d.getId(), d.getTitle(), d.getAmountMinor(), d.getCurrency(), d.getStageId(),
                stage == null ? null : stage.getKind(), d.getAccountId(), accountName, d.getContactId(), contactName,
                d.getSourceId(), d.getOwnerId(), d.getExpectedClose(), d.getStageChangedAt(), d.getClosedAt(),
                d.getClosedBy(), d.getLostReasonId(), d.getLostNote(), d.getCreatedAt(), d.getUpdatedAt(),
                d.getDeletedAt(), d.getVersion());
    }
}
