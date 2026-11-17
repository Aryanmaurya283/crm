package com.crm.sales;

import com.crm.shared.events.EntityType;
import java.time.Instant;

/**
 * Published (synchronously, inside the same transaction) when an account, contact or deal is
 * soft-deleted or restored, so other modules can react without the sales module depending on
 * them. The activity module, for example, cancels the record's open follow-ups so nobody gets
 * overdue alerts for a deleted deal, and brings them back on restore.
 */
public final class RecordLifecycle {

    private RecordLifecycle() {
    }

    /** {@code at} is the record's {@code deleted_at}, so dependents deleted with it can be matched on restore. */
    public record Deleted(EntityType type, long id, Instant at) {}

    public record Restored(EntityType type, long id, Instant deletedAt) {}
}
