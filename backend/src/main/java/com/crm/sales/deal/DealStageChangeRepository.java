package com.crm.sales.deal;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DealStageChangeRepository extends JpaRepository<DealStageChange, Long> {

    List<DealStageChange> findByDealIdOrderByChangedAtAscIdAsc(long dealId);
}
