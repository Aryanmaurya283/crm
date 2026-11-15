package com.crm.shared.tenancy;

import java.util.Map;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.stereotype.Component;

/**
 * Plugs {@link TenantContext} into Hibernate. Every entity extending {@link TenantScoped} then gets
 * {@code tenant_id = :current} added to its queries and set on insert automatically, so tenant
 * isolation does not depend on each query remembering a WHERE clause.
 */
@Component
public class TenantResolver implements CurrentTenantIdentifierResolver<Integer>, HibernatePropertiesCustomizer {

    @Override
    public Integer resolveCurrentTenantIdentifier() {
        return TenantContext.current();
    }

    /** A session opened for one tenant must not be reused for another. */
    @Override
    public boolean validateExistingCurrentSessions() {
        return true;
    }

    @Override
    public boolean isRoot(Integer tenantId) {
        return tenantId != null && tenantId == TenantContext.SYSTEM;
    }

    @Override
    public void customize(Map<String, Object> properties) {
        properties.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, this);
    }
}
