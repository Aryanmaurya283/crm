package com.crm.shared.tenancy;

/** Lets the security filter (in another package) bind and release the request's tenant. */
public final class TenantFilterSupport {

    private TenantFilterSupport() {
    }

    public static void bind(int tenantId) {
        TenantContext.set(tenantId);
    }

    public static void release() {
        TenantContext.clear();
    }
}
