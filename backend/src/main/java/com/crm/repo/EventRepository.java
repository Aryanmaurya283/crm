package com.crm.repo;

import com.crm.domain.Event;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, Long> {

    @Query("select e from Event e join fetch e.actor order by e.createdAt desc, e.id desc")
    List<Event> findLatest(Pageable page);

    @Query("select e from Event e join fetch e.actor a where a.id = :actorId order by e.createdAt desc, e.id desc")
    List<Event> findLatestByActor(@Param("actorId") Long actorId, Pageable page);

    /*
     * Keyset ("seek") pagination for older pages: continue strictly after the last row the client has,
     * using (createdAt, id) as the sort key. Unlike OFFSET, this stays fast deep into the history and
     * doesn't skip or repeat rows when new events arrive at the top of the feed.
     */
    @Query("""
            select e from Event e join fetch e.actor
            where e.createdAt < :beforeTime or (e.createdAt = :beforeTime and e.id < :beforeId)
            order by e.createdAt desc, e.id desc""")
    List<Event> findOlder(@Param("beforeTime") Instant beforeTime, @Param("beforeId") Long beforeId, Pageable page);

    @Query("""
            select e from Event e join fetch e.actor a
            where a.id = :actorId and (e.createdAt < :beforeTime or (e.createdAt = :beforeTime and e.id < :beforeId))
            order by e.createdAt desc, e.id desc""")
    List<Event> findOlderByActor(@Param("actorId") Long actorId, @Param("beforeTime") Instant beforeTime,
                                 @Param("beforeId") Long beforeId, Pageable page);

    @Query("select e from Event e join fetch e.actor where e.client.id = :clientId order by e.createdAt desc, e.id desc")
    List<Event> findByClient(@Param("clientId") Long clientId);
}
