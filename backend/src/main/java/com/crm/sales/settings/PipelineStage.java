package com.crm.sales.settings;

import com.crm.shared.tenancy.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.type.PostgreSQLEnumJdbcType;

/** A column of the pipeline board. Never deleted (deals and history point at it), only deactivated. */
@Entity
@Table(name = "pipeline_stages")
public class PipelineStage extends TenantScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "pipeline_id", nullable = false, updatable = false)
    private int pipelineId;

    @Enumerated(EnumType.STRING)
    @JdbcType(PostgreSQLEnumJdbcType.class)
    @Column(nullable = false, updatable = false, columnDefinition = "stage_kind")
    private StageKind kind;

    @Column(nullable = false)
    private short position;

    @Column(nullable = false)
    private short probability;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private String name;

    protected PipelineStage() {
    }

    public PipelineStage(int pipelineId, StageKind kind, String name, int position, int probability) {
        this.pipelineId = pipelineId;
        this.kind = kind;
        this.name = name.trim();
        this.position = (short) position;
        this.probability = (short) probability;
    }

    public Integer getId() { return id; }
    public int getPipelineId() { return pipelineId; }
    public StageKind getKind() { return kind; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = (short) position; }
    public int getProbability() { return probability; }
    public void setProbability(int probability) { this.probability = (short) probability; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name.trim(); }
}
