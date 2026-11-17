package com.crm.activity;

import com.crm.sales.SalesRecord;
import com.crm.shared.tenancy.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.type.PostgreSQLEnumJdbcType;

/** Something a user did with a customer: a call, meeting, email or note, on an account, contact and/or deal. */
@Entity
@Table(name = "activities")
public class Activity extends TenantScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Who did it. Activities stay with their author; they are not reassigned. */
    @Column(name = "user_id", nullable = false, updatable = false)
    private long userId;

    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "contact_id")
    private Long contactId;

    @Column(name = "deal_id")
    private Long dealId;

    @Enumerated(EnumType.STRING)
    @JdbcType(PostgreSQLEnumJdbcType.class)
    @Column(nullable = false, columnDefinition = "activity_type")
    private ActivityType type;

    /** When it happened, which may be earlier than when it was logged. */
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "duration_min")
    private Short durationMin;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = SalesRecord.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Activity() {
    }

    public Activity(long userId, ActivityType type, Instant occurredAt, String body) {
        this.userId = userId;
        this.type = type;
        this.occurredAt = occurredAt;
        this.body = body;
    }

    @PreUpdate
    void touch() {
        updatedAt = SalesRecord.now();
    }

    public void delete() {
        deletedAt = SalesRecord.now();
    }

    public void link(Long accountId, Long contactId, Long dealId) {
        this.accountId = accountId;
        this.contactId = contactId;
        this.dealId = dealId;
    }

    public Long getId() { return id; }
    public long getUserId() { return userId; }
    public Long getAccountId() { return accountId; }
    public Long getContactId() { return contactId; }
    public Long getDealId() { return dealId; }
    public ActivityType getType() { return type; }
    public void setType(ActivityType type) { this.type = type; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
    public Integer getDurationMin() { return durationMin == null ? null : durationMin.intValue(); }
    public void setDurationMin(Integer minutes) { this.durationMin = minutes == null ? null : minutes.shortValue(); }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public boolean isDeleted() { return deletedAt != null; }
}
