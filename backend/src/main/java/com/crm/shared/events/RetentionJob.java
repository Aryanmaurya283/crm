package com.crm.shared.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps the fast-growing tables bounded:
 * <ul>
 *   <li>creates next months' {@code events} partitions ahead of time;</li>
 *   <li>drops event partitions older than the retention period (whole partitions are dropped
 *       instantly, unlike a DELETE of millions of rows that bloats the table);</li>
 *   <li>deletes expired login sessions.</li>
 * </ul>
 * Safe to run on every instance at once: the SQL functions take an advisory lock and are idempotent.
 */
@Component
public class RetentionJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final JdbcTemplate jdbc;
    private final int monthsAhead;
    private final int retentionMonths;

    public RetentionJob(JdbcTemplate jdbc,
                        @Value("${app.events.partitions-ahead-months:3}") int monthsAhead,
                        @Value("${app.events.retention-months:0}") int retentionMonths) {
        this.jdbc = jdbc;
        this.monthsAhead = monthsAhead;
        this.retentionMonths = retentionMonths;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        ensurePartitions();
    }

    @Scheduled(cron = "${app.events.maintenance-cron:0 15 3 * * *}", zone = "UTC")
    public void nightly() {
        ensurePartitions();
        if (retentionMonths > 0) {
            Integer dropped = jdbc.queryForObject("SELECT drop_old_event_partitions(?)", Integer.class, retentionMonths);
            if (dropped != null && dropped > 0) {
                log.info("Dropped {} event partition(s) older than {} months", dropped, retentionMonths);
            }
        }
        int sessions = jdbc.update("DELETE FROM refresh_tokens WHERE expires_at < now() - INTERVAL '7 days'");
        if (sessions > 0) {
            log.info("Deleted {} expired login session(s)", sessions);
        }
    }

    void ensurePartitions() {
        Integer created = jdbc.queryForObject("SELECT ensure_event_partitions(?)", Integer.class, monthsAhead);
        if (created != null && created > 0) {
            log.info("Created {} event partition(s)", created);
        }
    }
}
