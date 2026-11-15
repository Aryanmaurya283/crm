package com.crm.shared.tenancy;

import java.util.function.Supplier;

/**
 * The tenant (customer company) the current thread is working for. Set per request from the
 * authenticated user's token, and explicitly by background jobs.
 *
 * <p>It fails closed: with no tenant set, Hibernate filters on {@link #NONE}, which matches no rows,
 * and an insert would violate the tenants foreign key. Forgetting to set it can therefore never leak
 * or mix data between tenants.
 */
public final class TenantContext {

    /** Matches no tenant. */
    public static final int NONE = 0;

    /** Unfiltered access across all tenants, for system jobs only. Inserts are still rejected. */
    public static final int SYSTEM = -1;

    private static final ThreadLocal<Integer> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static int current() {
        Integer tenant = CURRENT.get();
        return tenant == null ? NONE : tenant;
    }

    /** The current tenant, failing if none (or only the system context) is set. */
    public static int require() {
        int tenant = current();
        if (tenant <= 0) {
            throw new IllegalStateException("No tenant in context");
        }
        return tenant;
    }

    public static <T> T callAs(int tenantId, Supplier<T> work) {
        Integer previous = CURRENT.get();
        CURRENT.set(tenantId);
        try {
            return work.get();
        } finally {
            restore(previous);
        }
    }

    public static void runAs(int tenantId, Runnable work) {
        callAs(tenantId, () -> {
            work.run();
            return null;
        });
    }

    static void set(int tenantId) {
        CURRENT.set(tenantId);
    }

    static void clear() {
        CURRENT.remove();
    }

    private static void restore(Integer previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }
}
