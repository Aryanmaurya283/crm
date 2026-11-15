package com.crm.identity;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TeamRepository extends JpaRepository<Team, Long> {

    List<Team> findAllByOrderByNameAsc();

    List<Team> findByManagerId(Long managerId);

    @Query("select count(t) > 0 from Team t where lower(t.name) = lower(:name) and (:excludeId is null or t.id <> :excludeId)")
    boolean nameTaken(String name, Long excludeId);
}
