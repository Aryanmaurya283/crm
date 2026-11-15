package com.crm.shared.tenancy;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.annotations.TenantId;

/** Base class for every entity that belongs to one tenant. See {@link TenantResolver}. */
@MappedSuperclass
public abstract class TenantScoped {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private Integer tenantId;

    public Integer getTenantId() {
        return tenantId;
    }
}
