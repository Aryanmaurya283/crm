package com.crm.sales.settings;

import com.crm.shared.tenancy.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/**
 * A named option the customer configures (a lead source, a lost reason). Never deleted, because
 * records and reports refer to it by id; deactivating it hides it from new records only.
 */
@MappedSuperclass
public abstract class Choice extends TenantScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false)
    private short position;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private String name;

    protected Choice() {
    }

    protected Choice(String name, int position) {
        this.name = name.trim();
        this.position = (short) position;
    }

    public Integer getId() { return id; }
    public int getPosition() { return position; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name.trim(); }
}
