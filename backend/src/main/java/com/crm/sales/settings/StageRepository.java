package com.crm.sales.settings;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StageRepository extends JpaRepository<PipelineStage, Integer> {

    List<PipelineStage> findAllByOrderByPositionAsc();

    @Query("select coalesce(max(s.position), -1) from PipelineStage s where s.pipelineId = :pipelineId")
    int maxPosition(int pipelineId);

    @Query("select count(d) from Deal d where d.stageId = :stageId and d.deletedAt is null and d.closedAt is null")
    long openDealsInStage(int stageId);
}
