package com.crm.identity;

import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sets up a new customer company: the tenant, its first admin, and sensible defaults for the
 * settings it can later change (pipeline stages, lead sources, lost reasons).
 */
@Component
public class TenantProvisioner {

    /** Lead → Prospect → Client, plus Lost, matching how the marketing team described its process. */
    private static final List<Object[]> DEFAULT_STAGES = List.of(
            new Object[] {"Lead", "OPEN", 10},
            new Object[] {"Prospect", "OPEN", 40},
            new Object[] {"Client", "WON", 100},
            new Object[] {"Lost", "LOST", 0});

    private static final List<String> DEFAULT_SOURCES = List.of(
            "Website", "Referral", "Walk-in", "Cold call", "Social media", "Event", "Advertisement", "Other");

    private static final List<String> DEFAULT_LOST_REASONS = List.of(
            "Price too high", "Chose a competitor", "No budget", "No response", "Not a fit", "Other");

    private final TenantRepository tenants;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public TenantProvisioner(TenantRepository tenants, UserRepository users, PasswordEncoder encoder, JdbcTemplate jdbc,
                             TransactionTemplate tx) {
        this.tenants = tenants;
        this.users = users;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public record NewTenant(String name, String slug, String timezone, String currency, String locale,
                            String adminName, String adminEmail, String adminPassword) {}

    public record Provisioned(int tenantId, long adminId) {}

    public Provisioned provision(NewTenant req) {
        PasswordPolicy.check(req.adminPassword(), req.adminEmail());
        if (tenants.findBySlug(req.slug()).isPresent()) {
            throw ApiException.conflict("WORKSPACE_TAKEN", "That workspace name is taken.");
        }
        Tenant tenant = tx.execute(s -> tenants.saveAndFlush(
                new Tenant(req.name(), req.slug(), req.timezone(), req.currency(), req.locale())));
        int tenantId = tenant.getId();
        return TenantContext.callAs(tenantId, () -> tx.execute(s -> {
            int pipelineId = jdbc.queryForObject(
                    "INSERT INTO pipelines (tenant_id, name, is_default) VALUES (?, 'Sales', TRUE) RETURNING id",
                    Integer.class, tenantId);
            for (int i = 0; i < DEFAULT_STAGES.size(); i++) {
                Object[] stage = DEFAULT_STAGES.get(i);
                jdbc.update("""
                        INSERT INTO pipeline_stages (tenant_id, pipeline_id, name, kind, position, probability)
                        VALUES (?, ?, ?, CAST(? AS stage_kind), ?, ?)
                        """, tenantId, pipelineId, stage[0], stage[1], i, stage[2]);
            }
            for (int i = 0; i < DEFAULT_SOURCES.size(); i++) {
                jdbc.update("INSERT INTO lead_sources (tenant_id, name, position) VALUES (?, ?, ?)",
                        tenantId, DEFAULT_SOURCES.get(i), i);
            }
            for (int i = 0; i < DEFAULT_LOST_REASONS.size(); i++) {
                jdbc.update("INSERT INTO lost_reasons (tenant_id, name, position) VALUES (?, ?, ?)",
                        tenantId, DEFAULT_LOST_REASONS.get(i), i);
            }
            User admin = users.saveAndFlush(new User(req.adminName(), req.adminEmail(), Role.ADMIN,
                    encoder.encode(req.adminPassword())));
            return new Provisioned(tenantId, admin.getId());
        }));
    }
}
