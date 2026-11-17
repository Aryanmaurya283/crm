package com.crm.sales.contact;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ContactRepository extends JpaRepository<Contact, Long> {

    @Query("select c from Contact c where lower(c.email) = lower(:email) and c.deletedAt is null and (:excludeId is null or c.id <> :excludeId)")
    Optional<Contact> findLiveByEmail(String email, Long excludeId);

    /** Open deals that would be left with no party at all if this contact were deleted. */
    @Query("select count(d) from Deal d where d.contactId = :contactId and d.accountId is null and d.closedAt is null and d.deletedAt is null")
    long openDealsOnlyWith(long contactId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Contact c set c.ownerId = :to, c.version = c.version + 1, c.updatedAt = :at where c.ownerId = :from and c.deletedAt is null")
    int reassignAll(long from, long to, Instant at);
}
