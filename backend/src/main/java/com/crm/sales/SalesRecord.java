package com.crm.sales;

import com.crm.shared.tenancy.TenantScoped;
import com.crm.shared.web.ApiException;
import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * What accounts, contacts and deals have in common: an owner who is responsible for it, who created
 * it, optimistic locking, and soft deletion (a deleted record disappears from lists but keeps its
 * history and can be restored).
 */
@MappedSuperclass
public abstract class SalesRecord extends TenantScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private long ownerId;

    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected SalesRecord() {
    }

    protected SalesRecord(long ownerId, long createdBy) {
        this.ownerId = ownerId;
        this.createdBy = createdBy;
    }

    /** PostgreSQL keeps microseconds; matching that keeps returned timestamps equal to stored ones. */
    public static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @PreUpdate
    void touch() {
        updatedAt = now();
    }

    public void delete() {
        deletedAt = now();
    }

    public void restore() {
        deletedAt = null;
    }

    /** Optimistic locking for edits: {@code given} is the version of the copy the client edited. */
    public void checkVersion(Integer given) {
        if (given == null) {
            throw ApiException.badRequest("VERSION_REQUIRED", "Send the version of the record you edited.");
        }
        if (given != version) {
            throw ApiException.staleVersion();
        }
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public Long getId() { return id; }
    public long getOwnerId() { return ownerId; }
    public void setOwnerId(long ownerId) { this.ownerId = ownerId; }
    public long getCreatedBy() { return createdBy; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
}
