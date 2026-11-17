package com.crm.sales.deal;

import com.crm.sales.SalesRecord;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** An opportunity moving through the pipeline (Lead → Prospect → Client, or Lost). */
@Entity
@Table(name = "deals")
public class Deal extends SalesRecord {

    @Column(nullable = false)
    private String title;

    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "contact_id")
    private Long contactId;

    /** In minor units (paise, cents): exact, no floating-point rounding. */
    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "stage_id", nullable = false)
    private int stageId;

    @Column(name = "stage_changed_at", nullable = false)
    private Instant stageChangedAt = getCreatedAt();

    @Column(name = "source_id")
    private Integer sourceId;

    @Column(name = "expected_close")
    private LocalDate expectedClose;

    /** Set when the deal is won or lost; cleared when it is reopened. */
    @Column(name = "closed_at")
    private Instant closedAt;

    /** Who won it. Set only for won deals; revenue stays credited to them after a reassignment. */
    @Column(name = "closed_by")
    private Long closedBy;

    @Column(name = "lost_reason_id")
    private Integer lostReasonId;

    @Column(name = "lost_note")
    private String lostNote;

    protected Deal() {
    }

    public Deal(String title, String currency, int stageId, long ownerId, long createdBy) {
        super(ownerId, createdBy);
        this.title = title;
        this.currency = currency;
        this.stageId = stageId;
    }

    void moveTo(int stageId, Instant at) {
        this.stageId = stageId;
        this.stageChangedAt = at;
    }

    void markWon(Instant at) {
        closedAt = at;
        closedBy = getOwnerId();
        lostReasonId = null;
        lostNote = null;
    }

    void markLost(Instant at, int reasonId, String note) {
        closedAt = at;
        closedBy = null;
        lostReasonId = reasonId;
        lostNote = note;
    }

    void reopen() {
        closedAt = null;
        closedBy = null;
        lostReasonId = null;
        lostNote = null;
    }

    public boolean isClosed() {
        return closedAt != null;
    }

    public boolean isWon() {
        return closedBy != null;
    }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }
    public Long getContactId() { return contactId; }
    public void setContactId(Long contactId) { this.contactId = contactId; }
    public long getAmountMinor() { return amountMinor; }
    public void setAmountMinor(long amountMinor) { this.amountMinor = amountMinor; }
    public String getCurrency() { return currency; }
    public int getStageId() { return stageId; }
    public Instant getStageChangedAt() { return stageChangedAt; }
    public Integer getSourceId() { return sourceId; }
    public void setSourceId(Integer sourceId) { this.sourceId = sourceId; }
    public LocalDate getExpectedClose() { return expectedClose; }
    public void setExpectedClose(LocalDate expectedClose) { this.expectedClose = expectedClose; }
    public Instant getClosedAt() { return closedAt; }
    public Long getClosedBy() { return closedBy; }
    public Integer getLostReasonId() { return lostReasonId; }
    public String getLostNote() { return lostNote; }
}
