package com.crm.integrations.webhook;

import com.crm.shared.Money;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog.Recorded;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns recorded events into webhook deliveries: the outbox half of webhooks.
 *
 * <p>It runs inside the transaction of the change itself, so a delivery is queued if and only if
 * the change commits: the revenue system can never hear about a stage move that was rolled back,
 * and cannot miss one that happened, even if it is down at the time ({@link WebhookSender} keeps
 * retrying). The payload is a snapshot of the deal taken at that moment, so a delivery retried
 * hours later still describes the change it reports, not whatever the deal looks like by then.
 */
@Component
public class WebhookPublisher {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public WebhookPublisher(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @EventListener
    public void on(Recorded e) {
        String type = WebhookEvents.nameOf(e.type());
        if (type == null) {
            return;
        }
        List<Long> endpoints = jdbc.queryForList(
                "SELECT id FROM webhook_endpoints WHERE tenant_id = ? AND active AND ? = ANY (event_types)",
                Long.class, e.tenantId(), type);
        if (endpoints.isEmpty()) {
            return;
        }
        String payload = json.writeValueAsString(envelope(e, type));
        for (long endpoint : endpoints) {
            jdbc.update("""
                    INSERT INTO webhook_deliveries (endpoint_id, tenant_id, event_id, event_type, payload)
                    VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """, endpoint, e.tenantId(), e.id(), type, payload);
        }
    }

    /** {@code {id, type, createdAt, workspace, actor, data}}, the same shape for every event. */
    private Map<String, Object> envelope(Recorded e, String type) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", String.valueOf(e.id()));
        envelope.put("type", type);
        envelope.put("createdAt", e.createdAt().toString());
        envelope.put("workspace", jdbc.queryForObject("SELECT slug FROM tenants WHERE id = ?", String.class, e.tenantId()));
        envelope.put("actor", e.actorId() == null ? null : user(e.actorId()));
        Map<String, Object> data = new LinkedHashMap<>();
        if (e.entityType() == EntityType.DEAL && e.entityId() != null) {
            data.put("deal", deal(e.entityId()));
        }
        Map<String, ?> p = e.payload() == null ? Map.of() : e.payload();
        switch (e.type()) {
            case DEAL_STAGE_CHANGED -> data.put("previousStage", stage(((Number) p.get("from")).intValue()));
            case DEAL_UPDATED -> data.put("changes", p);
            case DEAL_REASSIGNED -> data.put("previousOwner", user(((Number) p.get("from")).longValue()));
            case SLA_BREACHED -> data.put("sla", Map.of("kind", p.get("kind"), "rule", p.get("label"),
                    "targetMinutes", p.get("targetMinutes"), "dueAt", p.get("dueAt")));
            default -> { }
        }
        envelope.put("data", data);
        return envelope;
    }

    /** Ping payload for "Send test". */
    static Map<String, Object> ping(String workspace, long endpointId) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", "ping-" + endpointId + "-" + System.currentTimeMillis());
        envelope.put("type", WebhookEvents.PING);
        envelope.put("createdAt", java.time.Instant.now().toString());
        envelope.put("workspace", workspace);
        envelope.put("actor", null);
        envelope.put("data", Map.of("message", "Test from Pipewise: if you can read this, the webhook works."));
        return envelope;
    }

    /** The deal as webhooks describe it; also used by workflows that call a webhook. */
    public Map<String, Object> deal(long id) {
        return jdbc.queryForObject("""
                SELECT d.id, d.title, d.amount_minor, d.currency, d.version, d.created_at, d.updated_at, d.closed_at,
                       d.expected_close, d.deleted_at, d.lost_note, d.stage_id,
                       a.id AS account_id, a.name AS account_name, a.domain AS account_domain,
                       c.id AS contact_id, trim(c.first_name || ' ' || coalesce(c.last_name, '')) AS contact_name,
                       c.email AS contact_email, c.phone AS contact_phone,
                       ls.name AS source, lr.name AS lost_reason, d.owner_id
                FROM deals d
                LEFT JOIN accounts a ON a.id = d.account_id
                LEFT JOIN contacts c ON c.id = d.contact_id
                LEFT JOIN lead_sources ls ON ls.id = d.source_id
                LEFT JOIN lost_reasons lr ON lr.id = d.lost_reason_id
                WHERE d.id = ?
                """, (rs, i) -> deal(rs), id);
    }

    private Map<String, Object> deal(ResultSet rs) throws SQLException {
        Map<String, Object> deal = new LinkedHashMap<>();
        String currency = rs.getString("currency").trim();
        deal.put("id", rs.getLong("id"));
        deal.put("title", rs.getString("title"));
        // A decimal string, never a float: 0.1 + 0.2 must not happen to revenue
        deal.put("amount", Money.decimal(rs.getLong("amount_minor"), currency).toPlainString());
        deal.put("amountMinor", rs.getLong("amount_minor"));
        deal.put("currency", currency);
        deal.put("stage", stage(rs.getInt("stage_id")));
        deal.put("owner", user(rs.getLong("owner_id")));
        Map<String, Object> account = null;
        if (rs.getObject("account_id") != null) {
            account = new LinkedHashMap<>();
            account.put("id", rs.getLong("account_id"));
            account.put("name", rs.getString("account_name"));
            account.put("domain", rs.getString("account_domain"));
        }
        deal.put("account", account);
        Map<String, Object> contact = null;
        if (rs.getObject("contact_id") != null) {
            contact = new LinkedHashMap<>();
            contact.put("id", rs.getLong("contact_id"));
            contact.put("name", rs.getString("contact_name"));
            contact.put("email", rs.getString("contact_email"));
            contact.put("phone", rs.getString("contact_phone"));
        }
        deal.put("contact", contact);
        deal.put("source", rs.getString("source"));
        deal.put("expectedClose", rs.getDate("expected_close") == null ? null : rs.getDate("expected_close").toLocalDate().toString());
        deal.put("closedAt", instant(rs, "closed_at"));
        deal.put("lostReason", rs.getString("lost_reason"));
        deal.put("lostNote", rs.getString("lost_note"));
        deal.put("createdAt", instant(rs, "created_at"));
        deal.put("updatedAt", instant(rs, "updated_at"));
        deal.put("deleted", rs.getTimestamp("deleted_at") != null);
        // Grows with every change: a receiver can ignore a delivery older than what it already has
        deal.put("version", rs.getInt("version"));
        return deal;
    }

    private Map<String, Object> stage(int id) {
        return jdbc.queryForObject("SELECT id, name, kind, probability FROM pipeline_stages WHERE id = ?",
                (rs, i) -> Map.of("id", rs.getInt("id"), "name", rs.getString("name"), "kind", rs.getString("kind"),
                        "probability", rs.getInt("probability")), id);
    }

    private Map<String, Object> user(long id) {
        return jdbc.queryForObject("SELECT id, name, email FROM users WHERE id = ?",
                (rs, i) -> Map.of("id", rs.getLong("id"), "name", rs.getString("name"), "email", rs.getString("email")), id);
    }

    private static String instant(ResultSet rs, String column) throws SQLException {
        var t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant().toString();
    }
}
