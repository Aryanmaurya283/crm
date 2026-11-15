package com.crm.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    /** Injected instead of calling Instant.now() directly where tests need to control time. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * The business time zone. Timestamps are stored as UTC (TIMESTAMPTZ); this zone only decides
     * where "today" and "this month" begin on dashboards, independent of the server's OS setting.
     */
    @Bean
    ZoneId businessZone(@Value("${app.timezone}") String zone) {
        return ZoneId.of(zone);
    }

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info().title("CRM API").version("1.0")
                        .description("Log in via POST /api/auth/login, then click Authorize and paste the token."))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}
