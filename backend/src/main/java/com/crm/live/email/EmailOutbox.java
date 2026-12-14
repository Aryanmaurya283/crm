package com.crm.live.email;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The transactional outbox for email.
 *
 * <p>{@link #enqueue} is called inside the business transaction, so an email is queued if and only
 * if the change that caused it commits. {@link #deliver} runs in the background: it claims due rows
 * with {@code FOR UPDATE SKIP LOCKED} (several app instances never send the same email), sends
 * them, and on failure retries with exponential backoff (1, 2, 4 ... 60 minutes), giving up after
 * {@value #MAX_ATTEMPTS} attempts. A permanent refusal ("user unknown") is given up on at once. Delivery is at-least-once: if the process dies between the SMTP
 * server accepting a message and the row being marked sent, that one email can be sent twice.
 */
@Component
public class EmailOutbox {

    static final int MAX_ATTEMPTS = 8;
    private static final int BATCH = 50;
    /** How long a claimed row is reserved for the worker sending it before another may retry it. */
    private static final Duration LEASE = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(EmailOutbox.class);

    private final JdbcTemplate jdbc;
    private final Mailer mailer;
    private final Counter sent;
    private final Counter failed;

    public EmailOutbox(JdbcTemplate jdbc, Mailer mailer, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.mailer = mailer;
        this.sent = metrics.counter("pipewise.email.sent");
        this.failed = metrics.counter("pipewise.email.failed");
        // Alert on these: a growing queue means the mail server is unreachable
        Gauge.builder("pipewise.email.outbox", () -> count("PENDING")).tag("status", "pending").register(metrics);
        Gauge.builder("pipewise.email.outbox", () -> count("FAILED")).tag("status", "failed").register(metrics);
    }

    /** Queues an email; returns false if one with the same key was already queued for this tenant. */
    public boolean enqueue(int tenantId, Long userId, String to, String subject, String body, String dedupeKey) {
        return jdbc.update("""
                INSERT INTO email_outbox (tenant_id, user_id, to_email, subject, body, dedupe_key)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, dedupe_key) DO NOTHING
                """, tenantId, userId, to, oneLine(subject, 200), body, dedupeKey) == 1;
    }

    private record Claimed(long id, String to, String subject, String body, int attempts) {}

    @Scheduled(fixedDelayString = "${app.mail.worker-interval:15s}", initialDelayString = "10s")
    public void scheduledDelivery() {
        deliver();
    }

    /** Sends everything that is due; returns how many were sent. */
    public int deliver() {
        int delivered = 0;
        List<Claimed> batch;
        do {
            batch = claim();
            for (Claimed email : batch) {
                try {
                    mailer.send(email.to(), email.subject(), email.body());
                    jdbc.update("UPDATE email_outbox SET status = 'SENT', sent_at = now(), last_error = NULL WHERE id = ?", email.id());
                    sent.increment();
                    delivered++;
                } catch (RuntimeException e) {
                    failed(email, e);
                }
            }
        } while (batch.size() == BATCH);
        return delivered;
    }

    /** Reserves due rows for this worker in one statement; each claim counts as an attempt. */
    private List<Claimed> claim() {
        return jdbc.query("""
                UPDATE email_outbox SET attempts = attempts + 1, next_attempt_at = now() + make_interval(secs => ?)
                WHERE id IN (SELECT id FROM email_outbox
                             WHERE status = 'PENDING' AND next_attempt_at <= now()
                             ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING id, to_email, subject, body, attempts
                """,
                (rs, i) -> new Claimed(rs.getLong("id"), rs.getString("to_email"), rs.getString("subject"),
                        rs.getString("body"), rs.getInt("attempts")),
                LEASE.toSeconds(), BATCH);
    }

    private void failed(Claimed email, RuntimeException e) {
        failed.increment();
        String error = oneLine(e.getClass().getSimpleName() + ": " + e.getMessage(), 500);
        if (e instanceof Mailer.PermanentFailure) {
            log.error("Email {} to {} refused permanently, not retrying: {}", email.id(), email.to(), error);
            jdbc.update("UPDATE email_outbox SET status = 'FAILED', last_error = ? WHERE id = ?", error, email.id());
            return;
        }
        if (email.attempts() >= MAX_ATTEMPTS) {
            log.error("Giving up on email {} to {} after {} attempts: {}", email.id(), email.to(), email.attempts(), error);
            jdbc.update("UPDATE email_outbox SET status = 'FAILED', last_error = ? WHERE id = ?", error, email.id());
            return;
        }
        long backoffMinutes = Math.min(60, 1L << (email.attempts() - 1));
        log.warn("Email {} to {} failed (attempt {}), retrying in {} min: {}", email.id(), email.to(), email.attempts(),
                backoffMinutes, error);
        jdbc.update("UPDATE email_outbox SET next_attempt_at = now() + make_interval(mins => ?), last_error = ? WHERE id = ?",
                (int) backoffMinutes, error, email.id());
    }

    /**
     * Sent emails are kept a while for support questions ("did the reminder go out?"), failed ones a
     * little longer for investigation, then removed, so the table holds weeks, not years.
     */
    @Scheduled(cron = "${app.events.maintenance-cron:0 15 3 * * *}", zone = "UTC")
    public void purgeOld() {
        jdbc.update("DELETE FROM email_outbox WHERE status = 'SENT' AND sent_at < now() - INTERVAL '30 days'");
        jdbc.update("DELETE FROM email_outbox WHERE status = 'FAILED' AND created_at < now() - INTERVAL '90 days'");
    }

    private double count(String status) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE status = CAST(? AS email_status)", Long.class, status);
        return n == null ? 0 : n;
    }

    /** No line breaks (they would allow header injection in a subject) and a length cap. */
    public static String oneLine(String s, int max) {
        String flat = s == null ? "" : s.replaceAll("[\\r\\n]+", " ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
