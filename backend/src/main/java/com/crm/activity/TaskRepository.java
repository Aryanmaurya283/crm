package com.crm.activity;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface TaskRepository extends JpaRepository<Task, Long> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.assigneeId = :to, t.version = t.version + 1, t.updatedAt = :at where t.assigneeId = :from and t.completedAt is null and t.deletedAt is null")
    int reassignOpen(long from, long to, Instant at);

    // Follow-ups cancelled together with the record they are about are stamped with the record's
    // deleted_at, so restoring the record brings back exactly these and no others.

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.deletedAt = :at, t.nextEmailAt = null where t.accountId = :id and t.completedAt is null and t.deletedAt is null")
    int cancelOpenForAccount(long id, Instant at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.deletedAt = :at, t.nextEmailAt = null where t.contactId = :id and t.completedAt is null and t.deletedAt is null")
    int cancelOpenForContact(long id, Instant at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.deletedAt = :at, t.nextEmailAt = null where t.dealId = :id and t.completedAt is null and t.deletedAt is null")
    int cancelOpenForDeal(long id, Instant at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.deletedAt = null where t.accountId = :id and t.deletedAt = :at")
    int restoreForAccount(long id, Instant at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.deletedAt = null where t.contactId = :id and t.deletedAt = :at")
    int restoreForContact(long id, Instant at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Task t set t.deletedAt = null where t.dealId = :id and t.deletedAt = :at")
    int restoreForDeal(long id, Instant at);
}
