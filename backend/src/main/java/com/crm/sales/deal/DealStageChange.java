package com.crm.sales.deal;

import com.crm.shared.tenancy.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** One move of a deal between stages; the raw data for funnel conversion and time-in-stage reports. */
@Entity
@Table(name = "deal_stage_changes")
public class DealStageChange extends TenantScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "deal_id", nullable = false, updatable = false)
    private long dealId;

    @Column(name = "from_stage_id", updatable = false)
    private Integer fromStageId;

    @Column(name = "to_stage_id", nullable = false, updatable = false)
    private int toStageId;

    @Column(name = "changed_by", nullable = false, updatable = false)
    private long changedBy;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    protected DealStageChange() {
    }

    DealStageChange(long dealId, Integer fromStageId, int toStageId, long changedBy, Instant changedAt) {
        this.dealId = dealId;
        this.fromStageId = fromStageId;
        this.toStageId = toStageId;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
    }

    public Long getId() { return id; }
    public long getDealId() { return dealId; }
    public Integer getFromStageId() { return fromStageId; }
    public int getToStageId() { return toStageId; }
    public long getChangedBy() { return changedBy; }
    public Instant getChangedAt() { return changedAt; }
}
