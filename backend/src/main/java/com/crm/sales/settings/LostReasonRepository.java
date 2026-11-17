package com.crm.sales.settings;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LostReasonRepository extends JpaRepository<LostReason, Integer> {

    List<LostReason> findAllByOrderByPositionAscNameAsc();

    @Query("select count(r) > 0 from LostReason r where lower(r.name) = lower(:name) and (:excludeId is null or r.id <> :excludeId)")
    boolean nameTaken(String name, Integer excludeId);

    @Query("select coalesce(max(r.position), -1) from LostReason r")
    int maxPosition();
}
