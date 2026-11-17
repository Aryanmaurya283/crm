package com.crm.sales.account;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, Long> {

    /** A live account with this (normalised) domain, other than {@code excludeId}. */
    @Query("select a from Account a where lower(a.domain) = :domain and a.deletedAt is null and (:excludeId is null or a.id <> :excludeId)")
    Optional<Account> findLiveByDomain(String domain, Long excludeId);

    @Query("select count(d) from Deal d where d.accountId = :accountId and d.closedAt is null and d.deletedAt is null")
    long openDeals(long accountId);

    /** First win among the account's live deals: when it became a client ({@code null} if never). */
    @Query("select min(d.closedAt) from Deal d where d.accountId = :accountId and d.closedBy is not null and d.deletedAt is null")
    Instant firstWin(long accountId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Account a set a.ownerId = :to, a.version = a.version + 1, a.updatedAt = :at where a.ownerId = :from and a.deletedAt is null")
    int reassignAll(long from, long to, Instant at);
}
