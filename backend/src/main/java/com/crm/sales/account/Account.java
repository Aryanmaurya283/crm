package com.crm.sales.account;

import com.crm.sales.SalesRecord;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A company the team sells to. Becomes a client when its first deal is won. */
@Entity
@Table(name = "accounts")
public class Account extends SalesRecord {

    @Column(nullable = false)
    private String name;

    /** Normalised (lower case, no scheme or www), unique among live accounts, for duplicate detection. */
    private String domain;

    private String industry;
    private String phone;
    private String website;
    private String city;

    /** ISO 3166-1 alpha-2, e.g. IN. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 2)
    private String country;

    @Column(name = "source_id")
    private Integer sourceId;

    @Column(columnDefinition = "text")
    private String notes;

    /** When the first deal was won; {@code null} while the account is still a lead or prospect. */
    @Column(name = "customer_since")
    private Instant customerSince;

    protected Account() {
    }

    public Account(String name, long ownerId, long createdBy) {
        super(ownerId, createdBy);
        this.name = name;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDomain() { return domain; }
    public void setDomain(String domain) { this.domain = domain; }
    public String getIndustry() { return industry; }
    public void setIndustry(String industry) { this.industry = industry; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getWebsite() { return website; }
    public void setWebsite(String website) { this.website = website; }
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
    public String getCountry() { return country; }
    public void setCountry(String country) { this.country = country; }
    public Integer getSourceId() { return sourceId; }
    public void setSourceId(Integer sourceId) { this.sourceId = sourceId; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getCustomerSince() { return customerSince; }
    public void setCustomerSince(Instant customerSince) { this.customerSince = customerSince; }
}
