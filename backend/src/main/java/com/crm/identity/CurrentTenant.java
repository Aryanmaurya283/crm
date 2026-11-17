package com.crm.identity;

import com.crm.shared.tenancy.TenantContext;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/** The company the current request works for: its currency, time zone and locale. */
@Component
public class CurrentTenant {

    private final TenantRepository tenants;

    public CurrentTenant(TenantRepository tenants) {
        this.tenants = tenants;
    }

    public Tenant get() {
        int id = TenantContext.require();
        return tenants.findById(id).orElseThrow(() -> new IllegalStateException("Tenant " + id + " does not exist"));
    }

    public ZoneId zone() {
        return ZoneId.of(get().getTimezone());
    }
}
