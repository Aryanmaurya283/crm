package com.crm.shared.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Background jobs run unless {@code app.scheduling.enabled=false} (tests trigger them directly).
 *
 * <p>They get their own threads. Otherwise Spring would run them on the WebSocket broker's
 * scheduler, and a slow mail server (sending can block for up to its 15 s timeout) would delay
 * live-feed delivery and heartbeats for every connected user.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig implements SchedulingConfigurer {

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        ThreadPoolTaskScheduler jobs = new ThreadPoolTaskScheduler();
        jobs.setPoolSize(3);
        jobs.setThreadNamePrefix("job-");
        jobs.setWaitForTasksToCompleteOnShutdown(true);
        jobs.setAwaitTerminationSeconds(20);
        jobs.initialize();
        registrar.setTaskScheduler(jobs);
    }
}
