package com.crm.live;

import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventType;
import java.time.Instant;

/**
 * One line of the activity feed, e.g. "Priya Sharma won ERP rollout (₹18,50,000.00)". The sentence is
 * built when read from codes and ids, so it always shows current names and costs no storage.
 */
public record FeedItem(long id, Instant at, EventType type, EntityType entityType, Long entityId, Long actorId,
                       String actorName, String summary) {}
