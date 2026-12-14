package com.crm.shared.config;

import com.crm.identity.security.AuthProperties;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Refuses to start in production with development settings, so a forgotten environment variable
 * fails the deployment loudly instead of running with a guessable signing key or demo logins.
 */
@Component
@Profile("prod")
public class ProductionGuard {

    private final AuthProperties auth;
    private final boolean demoData;
    private final boolean webhooksAllowLocal;

    public ProductionGuard(AuthProperties auth, @Value("${app.demo-data}") boolean demoData,
                           @Value("${app.webhooks.allow-local:false}") boolean webhooksAllowLocal) {
        this.auth = auth;
        this.demoData = demoData;
        this.webhooksAllowLocal = webhooksAllowLocal;
    }

    @PostConstruct
    void check() {
        if (auth.jwtSecret().getBytes(StandardCharsets.UTF_8).length < 32 || auth.jwtSecret().contains("dev-only")) {
            throw new IllegalStateException("Set JWT_SECRET to a random value of at least 32 bytes");
        }
        if (demoData) {
            throw new IllegalStateException("Demo data must be off in production (app.demo-data=false)");
        }
        if (!auth.cookieSecure()) {
            throw new IllegalStateException("Login cookies must be Secure in production");
        }
        if (webhooksAllowLocal) {
            throw new IllegalStateException("Webhooks must not reach internal addresses in production (app.webhooks.allow-local=false)");
        }
    }
}
