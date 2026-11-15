package com.crm.repo;

import com.crm.domain.FollowUp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FollowUpRepository extends JpaRepository<FollowUp, Long> {

    @Query("select f from FollowUp f join fetch f.client join fetch f.user where f.client.id = :clientId order by f.done, f.dueAt")
    List<FollowUp> findByClient(@Param("clientId") Long clientId);

    @Query("select f from FollowUp f join fetch f.client join fetch f.user u where u.id = :userId and f.done = false order by f.dueAt")
    List<FollowUp> findOpenByUser(@Param("userId") Long userId);

    @Query("select f from FollowUp f join fetch f.client join fetch f.user where f.done = false order by f.dueAt")
    List<FollowUp> findAllOpen();

    @Query("select f from FollowUp f join fetch f.client join fetch f.user where f.id = :id")
    Optional<FollowUp> findWithRelations(@Param("id") Long id);

    long countByUserIdAndDoneFalse(Long userId);

    long countByUserIdAndDoneFalseAndDueAtBefore(Long userId, Instant before);

    long countByDoneFalse();

    long countByDoneFalseAndDueAtBefore(Instant before);
}
