package com.crm.integrations.webhook;

import com.crm.live.email.EmailOutbox;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Delivers queued webhooks: an HTTPS POST of the JSON payload, signed so the receiver can prove it
 * came from us.
 *
 * <ul>
 *   <li><b>Signature</b> (the scheme Stripe uses): {@code Pipewise-Signature: t=<unix seconds>,v1=<hex>},
 *       where v1 is HMAC-SHA256 of {@code "<t>.<body>"} with the endpoint's secret. The receiver
 *       recomputes it and rejects a mismatch (forged) or an old t (replayed).</li>
 *   <li><b>Success</b> is any 2xx answer within 10 seconds. Anything else is retried after 1, 5 and
 *       30 minutes, then 2, 5, 10 and 10 hours: about a day in all, enough to ride out an outage.</li>
 *   <li><b>At least once:</b> a receiver may get the same delivery twice (e.g. it answered too
 *       slowly); {@code Pipewise-Event-Id} is the same each time, so it can ignore repeats.</li>
 *   <li><b>Broken endpoints are switched off</b> after {@value #DISABLE_AFTER} deliveries in a row
 *       are given up on, and the admins are emailed; one success resets the count.</li>
 *   <li>Rows are claimed with {@code FOR UPDATE SKIP LOCKED} and a lease, like the email outbox, so
 *       several app instances never send the same delivery at the same time.</li>
 * </ul>
 */
@Component
public class WebhookSender {

    /** Minutes to wait after each failed attempt; its length is the number of retries. */
    static final int[] BACKOFF_MINUTES = {1, 5, 30, 120, 300, 600, 600};
    static final int DISABLE_AFTER = 10;
    private static final int BATCH = 20;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration LEASE = Duration.ofMinutes(2);

    private static final Logger log = LoggerFactory.getLogger(WebhookSender.class);

    private final JdbcTemplate jdbc;
    private final UrlGuard guard;
    private final EmailOutbox emails;
    private final String publicUrl;
    private final HttpClient http;
    private final Counter sent;
    private final Counter failed;

    public WebhookSender(JdbcTemplate jdbc, UrlGuard guard, EmailOutbox emails, MeterRegistry metrics,
                         @Value("${app.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.emails = emails;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.sent = metrics.counter("pipewise.webhook.sent");
        this.failed = metrics.counter("pipewise.webhook.failed");
    }

    private record Claimed(long id, long endpointId, int tenantId, String url, String secret, String eventType, String payload,
                           Long eventId, int attempts) {}

    @Scheduled(fixedDelayString = "${app.webhooks.worker-interval:5s}", initialDelayString = "15s")
    public void scheduled() {
        deliver();
    }

    /** Sends everything due; returns how many were delivered. */
    public int deliver() {
        int delivered = 0;
        List<Claimed> batch;
        do {
            batch = claim();
            for (Claimed d : batch) {
                if (send(d)) {
                    delivered++;
                }
            }
        } while (batch.size() == BATCH);
        return delivered;
    }

    private List<Claimed> claim() {
        return jdbc.query("""
                UPDATE webhook_deliveries w SET attempts = w.attempts + 1, next_attempt_at = now() + make_interval(secs => ?)
                FROM webhook_endpoints e
                WHERE e.id = w.endpoint_id AND w.id IN (
                    SELECT d.id FROM webhook_deliveries d JOIN webhook_endpoints x ON x.id = d.endpoint_id AND x.active
                    WHERE d.status = 'PENDING' AND d.next_attempt_at <= now()
                    ORDER BY d.next_attempt_at, d.id LIMIT ? FOR UPDATE OF d SKIP LOCKED)
                RETURNING w.id, w.endpoint_id, w.tenant_id, e.url, e.secret, w.event_type, w.payload, w.event_id, w.attempts
                """,
                (rs, i) -> new Claimed(rs.getLong("id"), rs.getLong("endpoint_id"), rs.getInt("tenant_id"), rs.getString("url"),
                        rs.getString("secret"), rs.getString("event_type"), rs.getString("payload"),
                        (Long) rs.getObject("event_id"), rs.getInt("attempts")),
                LEASE.toSeconds(), BATCH);
    }

    private boolean send(Claimed d) {
        long started = System.nanoTime();
        Integer code = null;
        String error;
        try {
            URI uri = guard.check(d.url());
            long timestamp = Instant.now().getEpochSecond();
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "Pipewise-Webhooks/1.0")
                    .header("Pipewise-Event", d.eventType())
                    .header("Pipewise-Event-Id", d.eventId() == null ? "ping-" + d.id() : String.valueOf(d.eventId()))
                    .header("Pipewise-Delivery", String.valueOf(d.id()))
                    .header("Pipewise-Signature", "t=" + timestamp + ",v1=" + sign(d.secret(), timestamp, d.payload()))
                    .POST(HttpRequest.BodyPublishers.ofString(d.payload(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            code = response.statusCode();
            if (code >= 200 && code < 300) {
                int ms = (int) ((System.nanoTime() - started) / 1_000_000);
                jdbc.update("""
                        UPDATE webhook_deliveries SET status = 'SENT', delivered_at = now(), response_code = ?, duration_ms = ?,
                               last_error = NULL WHERE id = ?
                        """, code, ms, d.id());
                jdbc.update("UPDATE webhook_endpoints SET consecutive_failures = 0, last_success_at = now() WHERE id = ?",
                        d.endpointId());
                sent.increment();
                return true;
            }
            error = "The receiver answered HTTP " + code;
        } catch (UrlGuard.UnsafeUrl e) {
            error = e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error = "Interrupted while sending";
        } catch (Exception e) {
            error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        failed(d, code, (int) ((System.nanoTime() - started) / 1_000_000), EmailOutbox.oneLine(error, 500));
        return false;
    }

    private void failed(Claimed d, Integer code, int ms, String error) {
        failed.increment();
        int retry = d.attempts() - 1;
        if (retry < BACKOFF_MINUTES.length) {
            log.warn("Webhook delivery {} to {} failed (attempt {}), retrying in {} min: {}", d.id(), d.url(), d.attempts(),
                    BACKOFF_MINUTES[retry], error);
            jdbc.update("""
                    UPDATE webhook_deliveries SET next_attempt_at = now() + make_interval(mins => ?), response_code = ?,
                           duration_ms = ?, last_error = ? WHERE id = ?
                    """, BACKOFF_MINUTES[retry], code, ms, error, d.id());
            return;
        }
        log.error("Giving up on webhook delivery {} to {} after {} attempts: {}", d.id(), d.url(), d.attempts(), error);
        jdbc.update("UPDATE webhook_deliveries SET status = 'FAILED', response_code = ?, duration_ms = ?, last_error = ? WHERE id = ?",
                code, ms, error, d.id());
        Integer failures = jdbc.queryForObject("""
                UPDATE webhook_endpoints SET consecutive_failures = consecutive_failures + 1 WHERE id = ?
                RETURNING consecutive_failures
                """, Integer.class, d.endpointId());
        if (failures != null && failures >= DISABLE_AFTER) {
            disable(d, failures, error);
        }
    }

    /** Switches the endpoint off, fails what is still queued for it, and tells the admins. */
    private void disable(Claimed d, int failures, String error) {
        String reason = EmailOutbox.oneLine("Switched off automatically after " + failures
                + " deliveries in a row failed. Last error: " + error, 300);
        int changed = jdbc.update("UPDATE webhook_endpoints SET active = FALSE, disabled_reason = ? WHERE id = ? AND active",
                reason, d.endpointId());
        if (changed == 0) {
            return;
        }
        jdbc.update("""
                UPDATE webhook_deliveries SET status = 'FAILED', last_error = 'The endpoint was switched off'
                WHERE endpoint_id = ? AND status = 'PENDING'
                """, d.endpointId());
        log.error("Webhook endpoint {} ({}) switched off: {}", d.endpointId(), d.url(), reason);
        jdbc.query("SELECT id, email, name FROM users WHERE tenant_id = ? AND role = 'ADMIN' AND active", rs -> {
            String body = String.join("\n", "Hi " + rs.getString("name").split(" ")[0] + ",", "",
                    "Pipewise has stopped sending updates to this webhook, because the receiving system kept failing:", "",
                    "  " + d.url(), "", reason, "",
                    "Nothing else is sent to it until it is switched back on. Once the receiving system works again,",
                    "switch the webhook back on and resend the failed deliveries:", "",
                    "  " + publicUrl + "/integrations", "",
                    "You get this email because you are an admin in Pipewise.");
            emails.enqueue(d.tenantId(), rs.getLong("id"), rs.getString("email"), "Webhook switched off: " + d.url(), body,
                    "webhook-off:" + d.endpointId() + ":" + d.id());
        }, d.tenantId());
    }

    /** Hex HMAC-SHA256 of "timestamp.body". */
    public static String sign(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Cleans up: delivered rows are kept 30 days, failed ones 90, for the delivery log. */
    @Scheduled(cron = "${app.events.maintenance-cron:0 15 3 * * *}", zone = "UTC")
    public void purgeOld() {
        jdbc.update("DELETE FROM webhook_deliveries WHERE status = 'SENT' AND delivered_at < now() - INTERVAL '30 days'");
        jdbc.update("DELETE FROM webhook_deliveries WHERE status = 'FAILED' AND created_at < now() - INTERVAL '90 days'");
    }
}
