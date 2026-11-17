package com.crm.identity;

import com.crm.identity.TenantProvisioner.NewTenant;
import com.crm.identity.TenantProvisioner.Provisioned;
import com.crm.shared.tenancy.TenantContext;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * On first start (no tenants yet), creates either the demo company (development) or the real
 * company and its first admin from environment variables (production).
 */
@Component
@Order(1)
public class StartupProvisioning implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupProvisioning.class);

    static final String DEMO_ADMIN_PASSWORD = "Admin@12345";
    static final String DEMO_USER_PASSWORD = "Sales@12345";

    private final TenantRepository tenants;
    private final TenantProvisioner provisioner;
    private final UserRepository users;
    private final TeamRepository teams;
    private final PasswordEncoder encoder;
    private final boolean demoData;
    private final String workspace;
    private final String companyName;
    private final String adminEmail;
    private final String adminPassword;

    public StartupProvisioning(TenantRepository tenants, TenantProvisioner provisioner, UserRepository users,
                               TeamRepository teams, PasswordEncoder encoder,
                               @Value("${app.demo-data}") boolean demoData,
                               @Value("${app.auth.default-workspace}") String workspace,
                               @Value("${app.bootstrap.company-name:}") String companyName,
                               @Value("${app.bootstrap.admin-email:}") String adminEmail,
                               @Value("${app.bootstrap.admin-password:}") String adminPassword) {
        this.tenants = tenants;
        this.provisioner = provisioner;
        this.users = users;
        this.teams = teams;
        this.encoder = encoder;
        this.demoData = demoData;
        this.workspace = workspace;
        this.companyName = companyName;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (tenants.count() > 0) {
            return;
        }
        if (demoData) {
            seedDemo();
        } else if (!adminEmail.isBlank() && !adminPassword.isBlank()) {
            provisioner.provision(new NewTenant(companyName.isBlank() ? "My Company" : companyName, workspace,
                    "Asia/Kolkata", "INR", "en-IN", "Administrator", adminEmail, adminPassword));
            log.info("Created workspace '{}' with admin {}", workspace, adminEmail);
        } else {
            log.warn("No workspace exists. Set APP_BOOTSTRAP_ADMIN_EMAIL and APP_BOOTSTRAP_ADMIN_PASSWORD to create one.");
        }
    }

    private void seedDemo() {
        Provisioned demo = provisioner.provision(new NewTenant("Demo Company", workspace, "Asia/Kolkata", "INR", "en-IN",
                "Aarav Admin", "admin@pipewise.local", DEMO_ADMIN_PASSWORD));
        TenantContext.runAs(demo.tenantId(), () -> {
            User north = users.save(user("Meera Iyer", "meera@pipewise.local", Role.MANAGER));
            User south = users.save(user("Vikram Singh", "vikram@pipewise.local", Role.MANAGER));
            Team northTeam = teams.save(new Team("North", north.getId()));
            Team southTeam = teams.save(new Team("South", south.getId()));
            for (Object[] rep : List.of(
                    new Object[] {"Priya Sharma", "priya@pipewise.local", northTeam},
                    new Object[] {"Rahul Verma", "rahul@pipewise.local", northTeam},
                    new Object[] {"Ananya Gupta", "ananya@pipewise.local", southTeam})) {
                User u = user((String) rep[0], (String) rep[1], Role.REP);
                u.setTeamId(((Team) rep[2]).getId());
                users.save(u);
            }
        });
        log.info("Seeded demo workspace '{}': admin@pipewise.local / {} (others: {})", workspace, DEMO_ADMIN_PASSWORD,
                DEMO_USER_PASSWORD);
    }

    private User user(String name, String email, Role role) {
        return new User(name, email, role, encoder.encode(DEMO_USER_PASSWORD));
    }
}
