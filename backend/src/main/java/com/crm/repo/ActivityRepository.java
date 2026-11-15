package com.crm.repo;

import com.crm.domain.Activity;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ActivityRepository extends JpaRepository<Activity, Long> {

    @Query("select a from Activity a join fetch a.user where a.client.id = :clientId order by a.occurredAt desc")
    List<Activity> findByClient(@Param("clientId") Long clientId);

    @Query("""
            select a from Activity a join fetch a.user u join fetch a.client
            where a.occurredAt >= :from and a.occurredAt < :to and (:userId is null or u.id = :userId)
            order by a.occurredAt desc""")
    List<Activity> findForExport(@Param("from") Instant from, @Param("to") Instant to, @Param("userId") Long userId);
}
