package com.crm.sales.settings;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LeadSourceRepository extends JpaRepository<LeadSource, Integer> {

    List<LeadSource> findAllByOrderByPositionAscNameAsc();

    @Query("select count(s) > 0 from LeadSource s where lower(s.name) = lower(:name) and (:excludeId is null or s.id <> :excludeId)")
    boolean nameTaken(String name, Integer excludeId);

    @Query("select coalesce(max(s.position), -1) from LeadSource s")
    int maxPosition();
}
