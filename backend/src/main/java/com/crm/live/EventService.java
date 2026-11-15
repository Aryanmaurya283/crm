package com.crm.live;

import com.crm.domain.Client;
import com.crm.domain.Event;
import com.crm.domain.EventType;
import com.crm.domain.User;
import com.crm.dto.EventDto;
import com.crm.repo.EventRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Records what users do and pushes each event to live subscribers once the surrounding transaction
 * commits, so the admin feed never shows work that was rolled back.
 */
@Service
public class EventService {

    /** Spring application event carrying the data to broadcast after commit. */
    record Broadcast(EventDto event, Long ownerId) {}

    private final EventRepository events;
    private final ApplicationEventPublisher publisher;
    private final SimpMessagingTemplate messaging;

    public EventService(EventRepository events, ApplicationEventPublisher publisher, SimpMessagingTemplate messaging) {
        this.events = events;
        this.publisher = publisher;
        this.messaging = messaging;
    }

    /** {@code message} is phrased to follow the actor's name, e.g. "moved Acme from Lead to Prospect". */
    public void record(User actor, Client client, EventType type, String message) {
        Event event = new Event();
        event.setActor(actor);
        event.setClient(client);
        event.setClientName(client == null ? null : client.getName());
        event.setType(type);
        event.setMessage(message);
        events.save(event);
        Long ownerId = client == null ? null : client.getOwner().getId();
        publisher.publishEvent(new Broadcast(EventDto.of(event), ownerId));
    }

    @TransactionalEventListener(fallbackExecution = true)
    void broadcast(Broadcast broadcast) {
        messaging.convertAndSend("/topic/admin/events", broadcast.event());
        // Let the client's owner refresh too when someone else (e.g. an admin) changed their client
        if (broadcast.ownerId() != null && !broadcast.ownerId().equals(broadcast.event().actorId())) {
            messaging.convertAndSend("/topic/users/" + broadcast.ownerId() + "/events", broadcast.event());
        }
    }
}
