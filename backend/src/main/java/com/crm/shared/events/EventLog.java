package com.crm.shared.events;

import com.crm.shared.tenancy.TenantContext;
import java.time.Instant;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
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
 *
 * <p>Each event is also published in-process as {@link Recorded}; the live feed pushes it to
 * browsers once the transaction has committed.
 */
@Component
public class EventLog {

    /** An event that was just written (not yet committed if the caller is in a transaction). */
    public record Recorded(long id, Instant createdAt, int tenantId, EventType type, EntityType entityType,
                           Long entityId, Long actorId, Map<String, ?> payload) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final ApplicationEventPublisher publisher;

    public EventLog(JdbcTemplate jdbc, JsonMapper json, ApplicationEventPublisher publisher) {
        this.jdbc = jdbc;
        this.json = json;
        this.publisher = publisher;
    }

    public void record(EventType type, EntityType entityType, Long entityId, Long actorId, Map<String, ?> payload) {
        recordFor(TenantContext.require(), type, entityType, entityId, actorId, payload);
    }

    /** For callers that know the tenant but run outside a tenant context (e.g. login, background jobs). */
    public void recordFor(int tenantId, EventType type, EntityType entityType, Long entityId, Long actorId,
                          Map<String, ?> payload) {
        Map<String, ?> stored = payload == null || payload.isEmpty() ? null : payload;
        Recorded recorded = jdbc.queryForObject("""
                INSERT INTO events (tenant_id, actor_id, type, entity_type, entity_id, payload)
                VALUES (?, ?, CAST(? AS event_type), CAST(? AS entity_type), ?, CAST(? AS jsonb))
                RETURNING id, created_at
                """,
                (rs, i) -> new Recorded(rs.getLong("id"), rs.getTimestamp("created_at").toInstant(), tenantId, type,
                        entityType, entityId, actorId, stored),
                tenantId, actorId, type.name(), entityType == null ? null : entityType.name(), entityId,
                stored == null ? null : json.writeValueAsString(stored));
        publisher.publishEvent(recorded);
    }
}
