package com.crm.activity;

import com.crm.sales.SalesRecord;
import com.crm.shared.tenancy.TenantScoped;
import com.crm.shared.web.ApiException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/** A follow-up: something someone must do by a due time, optionally about an account, contact or deal. */
@Entity
@Table(name = "tasks")
public class Task extends TenantScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "assignee_id", nullable = false)
    private long assigneeId;

    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;

    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "contact_id")
    private Long contactId;

    @Column(name = "deal_id")
    private Long dealId;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "text")
    private String notes;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    /** When the overdue alert was queued; cleared when the due time moves, so a new deadline gets a new alert. */
    @Column(name = "overdue_notified_at")
    private Instant overdueNotifiedAt;

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = SalesRecord.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Task() {
    }

    public Task(String title, Instant dueAt, long assigneeId, long createdBy) {
        this.title = title;
        this.dueAt = dueAt;
        this.assigneeId = assigneeId;
        this.createdBy = createdBy;
    }

    @PreUpdate
    void touch() {
        updatedAt = SalesRecord.now();
    }

    public void checkVersion(Integer given) {
        if (given == null) {
            throw ApiException.badRequest("VERSION_REQUIRED", "Send the version of the follow-up you edited.");
        }
        if (given != version) {
            throw ApiException.staleVersion();
        }
    }

    public void setDueAt(Instant dueAt) {
        if (!dueAt.equals(this.dueAt)) {
            this.dueAt = dueAt;
            overdueNotifiedAt = null;
        }
    }

    public void complete() {
        if (completedAt == null) {
            completedAt = SalesRecord.now();
        }
    }

    public void reopen() {
        completedAt = null;
        overdueNotifiedAt = null;
    }

    public void delete() {
        deletedAt = SalesRecord.now();
    }

    public void link(Long accountId, Long contactId, Long dealId) {
        this.accountId = accountId;
        this.contactId = contactId;
        this.dealId = dealId;
    }

    public boolean isDone() { return completedAt != null; }
    public boolean isDeleted() { return deletedAt != null; }
    public Long getId() { return id; }
    public long getAssigneeId() { return assigneeId; }
    public void setAssigneeId(long assigneeId) { this.assigneeId = assigneeId; }
    public long getCreatedBy() { return createdBy; }
    public Long getAccountId() { return accountId; }
    public Long getContactId() { return contactId; }
    public Long getDealId() { return dealId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getDueAt() { return dueAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getOverdueNotifiedAt() { return overdueNotifiedAt; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
}
