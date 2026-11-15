package com.crm.shared.events;

import com.crm.shared.tenancy.TenantContext;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends to the {@code events} table: the audit trail and the source of the activity feed.
 *
 * <p>Written with plain JDBC in the caller's transaction, so an event exists if and only if the
 * change it describes was committed. Rows store codes, ids and a small JSON payload (for updates,
 * the changed fields as {@code {"field": [old, new]}}); the readable sentence is built when the
 * feed is displayed.
 */
@Component
public class EventLog {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public EventLog(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(EventType type, EntityType entityType, Long entityId, Long actorId, Map<String, ?> payload) {
        recordFor(TenantContext.require(), type, entityType, entityId, actorId, payload);
    }

    /** For callers that know the tenant but run outside a tenant context (e.g. login). */
    public void recordFor(int tenantId, EventType type, EntityType entityType, Long entityId, Long actorId,
                          Map<String, ?> payload) {
        jdbc.update("""
                INSERT INTO events (tenant_id, actor_id, type, entity_type, entity_id, payload)
                VALUES (?, ?, CAST(? AS event_type), CAST(? AS entity_type), ?, CAST(? AS jsonb))
                """,
                tenantId, actorId, type.name(), entityType == null ? null : entityType.name(), entityId,
                payload == null || payload.isEmpty() ? null : json.writeValueAsString(payload));
    }
}
