package com.crm.sales.deal;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DealRepository extends JpaRepository<Deal, Long> {

    /** Moves only open deals: closed ones stay with the person who closed them, for reports. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Deal d set d.ownerId = :to, d.version = d.version + 1, d.updatedAt = :at where d.ownerId = :from and d.closedAt is null and d.deletedAt is null")
    int reassignOpen(long from, long to, Instant at);
}
