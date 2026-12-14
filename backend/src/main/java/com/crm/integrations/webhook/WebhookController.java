package com.crm.integrations.webhook;

import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Admins connect other systems here: add an endpoint, pick its events, send a test, watch the
 * delivery log, resend. The signing secret is shown only when it is created or rotated.
 */
@RestController
@RequestMapping("/api/v1/admin/webhooks")
@PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
@Transactional
public class WebhookController {

    private static final int MAX_ENDPOINTS = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final UrlGuard guard;
    private final EventLog events;
    private final JsonMapper json;

    public WebhookController(JdbcTemplate jdbc, UrlGuard guard, EventLog events, JsonMapper json) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
        this.json = json;
    }

    public record EventInfo(String type, String description) {}

    public record Endpoint(long id, String url, String description, List<String> events, boolean active, String disabledReason,
                           String secretHint, Instant createdAt, Instant lastSuccessAt, int consecutiveFailures,
                           long pending, long failed) {}

    /** {@code secret} is filled only in the answer to create and rotate-secret. */
    public record EndpointWithSecret(Endpoint endpoint, String secret) {}

    public record EndpointInput(@NotBlank @Size(max = 500) String url, @Size(max = 200) String description,
                                @NotEmpty List<String> events, Boolean active) {}

    public record Delivery(long id, String eventType, String eventId, String status, int attempts, Integer responseCode,
                           Integer durationMs, String lastError, Instant createdAt, Instant deliveredAt, Instant nextAttemptAt,
                           String payload) {}

    @GetMapping("/events")
    public List<EventInfo> eventTypes() {
        return WebhookEvents.CATALOGUE.entrySet().stream().map(e -> new EventInfo(e.getKey(), e.getValue())).toList();
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Endpoint> list() {
        return jdbc.query(SELECT + " WHERE e.tenant_id = ? ORDER BY e.id", (rs, i) -> endpoint(rs), TenantContext.require());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EndpointWithSecret create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody EndpointInput in) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM webhook_endpoints WHERE tenant_id = ?", Integer.class,
                TenantContext.require());
        if (count != null && count >= MAX_ENDPOINTS) {
            throw ApiException.badRequest("TOO_MANY", "A company can have at most " + MAX_ENDPOINTS + " webhooks.");
        }
        String url = safeUrl(in.url());
        String secret = newSecret();
        Long id = jdbc.queryForObject("""
                INSERT INTO webhook_endpoints (tenant_id, created_by, url, description, event_types, secret, active)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, TenantContext.require(), me.id(), url, blankToNull(in.description()),
                events(in.events()), secret, in.active() == null || in.active());
        audit(me, "created", id, url);
        return new EndpointWithSecret(get(id), secret);
    }

    @PutMapping("/{id}")
    public Endpoint update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody EndpointInput in) {
        Endpoint before = get(id);
        String url = safeUrl(in.url());
        boolean active = in.active() == null ? before.active() : in.active();
        jdbc.update("""
                UPDATE webhook_endpoints SET url = ?, description = ?, event_types = ?, active = ?,
                       disabled_reason = CASE WHEN ? THEN NULL ELSE disabled_reason END,
                       consecutive_failures = CASE WHEN ? THEN 0 ELSE consecutive_failures END
                WHERE id = ?
                """, url, blankToNull(in.description()), events(in.events()), active, active, active && !before.active(), id);
        if (before.active() && !active) {
            jdbc.update("""
                    UPDATE webhook_deliveries SET status = 'FAILED', last_error = 'The endpoint was switched off'
                    WHERE endpoint_id = ? AND status = 'PENDING'
                    """, id);
        }
        audit(me, "updated", id, url + (active ? "" : " (off)"));
        return get(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        Endpoint before = get(id);
        jdbc.update("DELETE FROM webhook_endpoints WHERE id = ?", id);
        audit(me, "deleted", id, before.url());
    }

    /** A new secret works at once; the receiver must be updated with it. */
    @PostMapping("/{id}/rotate-secret")
    public EndpointWithSecret rotate(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        get(id);
        String secret = newSecret();
        jdbc.update("UPDATE webhook_endpoints SET secret = ? WHERE id = ?", secret, id);
        audit(me, "secret rotated", id, get(id).url());
        return new EndpointWithSecret(get(id), secret);
    }

    /** Queues a "ping" to the endpoint; the delivery log shows the answer a few seconds later. */
    @PostMapping("/{id}/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Delivery test(@PathVariable long id) {
        Endpoint endpoint = get(id);
        if (!endpoint.active()) {
            throw ApiException.badRequest("ENDPOINT_OFF", "Switch the webhook on first.");
        }
        String workspace = jdbc.queryForObject("SELECT slug FROM tenants WHERE id = ?", String.class, TenantContext.require());
        Long delivery = jdbc.queryForObject("""
                INSERT INTO webhook_deliveries (endpoint_id, tenant_id, event_type, payload) VALUES (?, ?, ?, ?) RETURNING id
                """, Long.class, id, TenantContext.require(), WebhookEvents.PING,
                json.writeValueAsString(WebhookPublisher.ping(workspace, id)));
        return delivery(delivery);
    }

    @GetMapping("/{id}/deliveries")
    @Transactional(readOnly = true)
    public List<Delivery> deliveries(@PathVariable long id, @RequestParam(required = false) String status) {
        get(id);
        if (status != null && !List.of("PENDING", "SENT", "FAILED").contains(status)) {
            throw ApiException.badRequest("BAD_STATUS", "Status is PENDING, SENT or FAILED.");
        }
        return jdbc.query(DELIVERY + " WHERE endpoint_id = ? AND (CAST(? AS webhook_status) IS NULL OR status = CAST(? AS webhook_status))"
                        + " ORDER BY id DESC LIMIT 50",
                (rs, i) -> delivery(rs), id, status, status);
    }

    /** Sends a delivery again soon, whatever its state (e.g. after the receiver was fixed). */
    @PostMapping("/deliveries/{deliveryId}/retry")
    public Delivery retry(@PathVariable long deliveryId) {
        int changed = jdbc.update("""
                UPDATE webhook_deliveries SET status = 'PENDING', attempts = 0, next_attempt_at = now(), last_error = NULL
                WHERE id = ? AND tenant_id = ? AND status <> 'PENDING'
                """, deliveryId, TenantContext.require());
        if (changed == 0) {
            delivery(deliveryId);
        }
        return delivery(deliveryId);
    }

    /** Resends every failed delivery of an endpoint. */
    @PostMapping("/{id}/retry-failed")
    public Map<String, Integer> retryFailed(@PathVariable long id) {
        get(id);
        int n = jdbc.update("""
                UPDATE webhook_deliveries SET status = 'PENDING', attempts = 0, next_attempt_at = now(), last_error = NULL
                WHERE endpoint_id = ? AND status = 'FAILED'
                """, id);
        return Map.of("queued", n);
    }

    // --- Helpers ----------------------------------------------------------------------------------

    private static final String SELECT = """
            SELECT e.id, e.url, e.description, e.event_types, e.active, e.disabled_reason, e.secret, e.created_at,
                   e.last_success_at, e.consecutive_failures,
                   (SELECT count(*) FROM webhook_deliveries d WHERE d.endpoint_id = e.id AND d.status = 'PENDING') AS pending,
                   (SELECT count(*) FROM webhook_deliveries d WHERE d.endpoint_id = e.id AND d.status = 'FAILED'
                      AND d.created_at > now() - INTERVAL '7 days') AS failed
            FROM webhook_endpoints e""";

    private static final String DELIVERY = """
            SELECT id, event_type, event_id, status, attempts, response_code, duration_ms, last_error, created_at,
                   delivered_at, next_attempt_at, payload
            FROM webhook_deliveries""";

    private Endpoint get(long id) {
        return jdbc.query(SELECT + " WHERE e.id = ? AND e.tenant_id = ?", (rs, i) -> endpoint(rs), id, TenantContext.require())
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Webhook"));
    }

    private Delivery delivery(long id) {
        return jdbc.query(DELIVERY + " WHERE id = ? AND tenant_id = ?", (rs, i) -> delivery(rs), id, TenantContext.require())
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Delivery"));
    }

    private static Endpoint endpoint(java.sql.ResultSet rs) throws java.sql.SQLException {
        String secret = rs.getString("secret");
        return new Endpoint(rs.getLong("id"), rs.getString("url"), rs.getString("description"),
                List.of((String[]) rs.getArray("event_types").getArray()), rs.getBoolean("active"), rs.getString("disabled_reason"),
                secret.substring(0, 6) + "…" + secret.substring(secret.length() - 4), instant(rs, "created_at"),
                instant(rs, "last_success_at"), rs.getInt("consecutive_failures"), rs.getLong("pending"), rs.getLong("failed"));
    }

    private static Delivery delivery(java.sql.ResultSet rs) throws java.sql.SQLException {
        Object eventId = rs.getObject("event_id");
        return new Delivery(rs.getLong("id"), rs.getString("event_type"), eventId == null ? null : eventId.toString(),
                rs.getString("status"), rs.getInt("attempts"), (Integer) intOrNull(rs, "response_code"),
                (Integer) intOrNull(rs, "duration_ms"), rs.getString("last_error"), instant(rs, "created_at"),
                instant(rs, "delivered_at"), "PENDING".equals(rs.getString("status")) ? instant(rs, "next_attempt_at") : null,
                rs.getString("payload"));
    }

    private static Integer intOrNull(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        var t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private String safeUrl(String url) {
        try {
            return guard.check(url).toString();
        } catch (UrlGuard.UnsafeUrl e) {
            throw ApiException.badRequest("UNSAFE_URL", e.getMessage());
        }
    }

    private static String[] events(List<String> requested) {
        LinkedHashSet<String> chosen = new LinkedHashSet<>();
        for (String type : requested) {
            if (!WebhookEvents.CATALOGUE.containsKey(type)) {
                throw ApiException.badRequest("UNKNOWN_EVENT", "Unknown event: " + type);
            }
            chosen.add(type);
        }
        return chosen.toArray(String[]::new);
    }

    /** whsec_ and 32 random bytes: long enough that it cannot be guessed. */
    private static String newSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void audit(CurrentUser me, String what, long id, String url) {
        events.record(EventType.SETTINGS_UPDATED, EntityType.TENANT, (long) TenantContext.require(), me.id(),
                Map.of("webhook", what, "webhookId", id, "url", url));
    }
}
