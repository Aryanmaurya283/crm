package com.crm.live;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog.Recorded;
import com.crm.shared.events.EventType;
import com.crm.shared.web.CursorPage;
import com.crm.shared.web.CursorPage.Cursor;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The activity feed, newest first: the history the live WebSocket stream continues from. Same
 * visibility as records: admins see everyone's work, managers their team's, reps their own.
 */
@RestController
@RequestMapping("/api/v1/feed")
public class FeedController {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final AccessScopes scopes;
    private final FeedFormatter formatter;
    private final JsonMapper json;

    public FeedController(NamedParameterJdbcTemplate jdbc, AccessScopes scopes, FeedFormatter formatter, JsonMapper json) {
        this.jdbc = jdbc;
        this.scopes = scopes;
        this.formatter = formatter;
        this.json = json;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public CursorPage<FeedItem> feed(@AuthenticationPrincipal CurrentUser me,
                                     @RequestParam(required = false) Long userId,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(required = false) Integer limit) {
        AccessScope scope = scopes.of(me);
        int size = CursorPage.size(limit);
        Map<String, Object> params = new HashMap<>();
        params.put("tenant", me.tenantId());
        params.put("types", FeedFormatter.FEED_TYPES.stream().map(Enum::name).toList());
        params.put("limit", size + 1);
        // Plain SQL (events is not an entity), so the tenant condition is written out explicitly.
        // The subject of a system event (an overdue follow-up) is its assignee.
        StringBuilder sql = new StringBuilder("""
                SELECT id, created_at, type::text AS type, entity_type::text AS entity_type, entity_id, actor_id,
                       payload::text AS payload
                FROM events
                WHERE tenant_id = :tenant AND type::text IN (:types)
                """);
        String subject = "coalesce(actor_id, (payload->>'assigneeId')::bigint)";
        if (!scope.all()) {
            sql.append(" AND ").append(subject).append(" IN (:scope)");
            params.put("scope", scope.userIds());
        }
        if (userId != null) {
            sql.append(" AND ").append(subject).append(" = :userId");
            params.put("userId", userId);
        }
        Cursor after = Cursor.decode(cursor);
        if (after != null) {
            sql.append(" AND (created_at, id) < (:at, :id)");
            params.put("at", Timestamp.from(after.at()));
            params.put("id", after.id());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");

        List<Recorded> rows = jdbc.query(sql.toString(), params, (rs, i) -> {
            String payload = rs.getString("payload");
            String entityType = rs.getString("entity_type");
            return new Recorded(rs.getLong("id"), rs.getTimestamp("created_at").toInstant(), me.tenantId(),
                    EventType.valueOf(rs.getString("type")), entityType == null ? null : EntityType.valueOf(entityType),
                    (Long) rs.getObject("entity_id"), (Long) rs.getObject("actor_id"),
                    payload == null ? null : json.readValue(payload, MAP));
        });
        boolean more = rows.size() > size;
        List<Recorded> kept = more ? rows.subList(0, size) : rows;
        List<FeedItem> items = formatter.format(kept);
        String next = more ? new Cursor(kept.get(kept.size() - 1).createdAt(), kept.get(kept.size() - 1).id()).encode() : null;
        return new CursorPage<>(items, next);
    }
}
