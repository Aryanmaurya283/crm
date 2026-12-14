package com.crm.integrations.webhook;

import com.crm.shared.events.EventType;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The events other systems can subscribe to, under public names ("deal.stage_changed") that stay
 * stable even if internal event names change: this list is a contract with the receivers.
 */
public final class WebhookEvents {

    /** Sent by "Send test"; every endpoint receives it whatever it subscribed to. */
    public static final String PING = "ping";

    private static final Map<EventType, String> NAMES = new EnumMap<>(EventType.class);
    /** Public name -> description for the admin screen, in display order. */
    public static final Map<String, String> CATALOGUE = new LinkedHashMap<>();

    static {
        add(EventType.DEAL_CREATED, "deal.created", "A new deal (lead) is added");
        add(EventType.DEAL_STAGE_CHANGED, "deal.stage_changed", "A deal moves to another stage, e.g. Lead to Prospect");
        add(EventType.DEAL_WON, "deal.won", "A deal is won: the revenue is booked");
        add(EventType.DEAL_LOST, "deal.lost", "A deal is lost");
        add(EventType.DEAL_REOPENED, "deal.reopened", "A won or lost deal is reopened (revenue is reversed)");
        add(EventType.DEAL_UPDATED, "deal.updated", "A deal's value, expected close date or other details change");
        add(EventType.DEAL_REASSIGNED, "deal.reassigned", "A deal gets a new owner");
        add(EventType.DEAL_DELETED, "deal.deleted", "A deal is deleted");
        add(EventType.DEAL_RESTORED, "deal.restored", "A deleted deal is restored");
        add(EventType.SLA_BREACHED, "sla.breached", "A deal misses its SLA");
    }

    private WebhookEvents() {}

    private static void add(EventType type, String name, String description) {
        NAMES.put(type, name);
        CATALOGUE.put(name, description);
    }

    /** The public name of an internal event, or null if it is not offered to webhooks. */
    public static String nameOf(EventType type) {
        return NAMES.get(type);
    }
}
