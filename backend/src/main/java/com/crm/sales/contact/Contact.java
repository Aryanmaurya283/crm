package com.crm.sales.contact;

import com.crm.sales.SalesRecord;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A person: someone at an account, or an individual customer with no company. */
@Entity
@Table(name = "contacts")
public class Contact extends SalesRecord {

    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "first_name", nullable = false)
    private String firstName;

    @Column(name = "last_name")
    private String lastName;

    private String email;

    /** As typed, for display. */
    private String phone;

    /** Normalised for matching; {@code null} when the typed phone could not be read as a number. */
    @Column(name = "phone_e164")
    private String phoneE164;

    @Column(name = "job_title")
    private String jobTitle;

    @Column(name = "source_id")
    private Integer sourceId;

    @Column(columnDefinition = "text")
    private String notes;

    protected Contact() {
    }

    public Contact(String firstName, long ownerId, long createdBy) {
        super(ownerId, createdBy);
        this.firstName = firstName;
    }

    public String fullName() {
        return lastName == null ? firstName : firstName + " " + lastName;
    }

    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }
    public String getFirstName() { return firstName; }
    public void setFirstName(String firstName) { this.firstName = firstName; }
    public String getLastName() { return lastName; }
    public void setLastName(String lastName) { this.lastName = lastName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getPhoneE164() { return phoneE164; }
    public void setPhoneE164(String phoneE164) { this.phoneE164 = phoneE164; }
    public String getJobTitle() { return jobTitle; }
    public void setJobTitle(String jobTitle) { this.jobTitle = jobTitle; }
    public Integer getSourceId() { return sourceId; }
    public void setSourceId(Integer sourceId) { this.sourceId = sourceId; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
