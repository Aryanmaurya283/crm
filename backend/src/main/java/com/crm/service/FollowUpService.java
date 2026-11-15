package com.crm.service;

import com.crm.domain.Client;
import com.crm.domain.EventType;
import com.crm.domain.FollowUp;
import com.crm.dto.FollowUpDto;
import com.crm.dto.Requests;
import com.crm.live.EventService;
import com.crm.repo.FollowUpRepository;
import com.crm.repo.UserRepository;
import com.crm.security.CurrentUser;
import com.crm.web.ApiException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FollowUpService {

    private final FollowUpRepository followUps;
    private final UserRepository users;
    private final ClientService clientService;
    private final EventService events;
    private final DateTimeFormatter dueFormat;

    public FollowUpService(FollowUpRepository followUps, UserRepository users, ClientService clientService,
                           EventService events, ZoneId businessZone) {
        this.followUps = followUps;
        this.users = users;
        this.clientService = clientService;
        this.events = events;
        this.dueFormat = DateTimeFormatter.ofPattern("d MMM, h:mm a").withZone(businessZone);
    }

    @Transactional(readOnly = true)
    public List<FollowUpDto> forClient(CurrentUser me, Long clientId) {
        clientService.loadAccessible(me, clientId);
        return followUps.findByClient(clientId).stream().map(FollowUpDto::of).toList();
    }

    /** Open follow-ups for the current marketing person, or for anyone (optionally one user) when admin. */
    @Transactional(readOnly = true)
    public List<FollowUpDto> open(CurrentUser me, Long userId) {
        List<FollowUp> result;
        if (!me.isAdmin()) {
            result = followUps.findOpenByUser(me.id());
        } else if (userId != null) {
            result = followUps.findOpenByUser(userId);
        } else {
            result = followUps.findAllOpen();
        }
        return result.stream().map(FollowUpDto::of).toList();
    }

    /** The follow-up belongs to the client's owner, even when an admin schedules it. */
    @Transactional
    public FollowUpDto create(CurrentUser me, Long clientId, Requests.CreateFollowUp req) {
        Client client = clientService.loadAccessible(me, clientId);
        FollowUp followUp = new FollowUp();
        followUp.setClient(client);
        followUp.setUser(client.getOwner());
        followUp.setTitle(req.title().trim());
        followUp.setDueAt(req.dueAt());
        followUps.save(followUp);

        events.record(users.getReferenceById(me.id()), client, EventType.FOLLOW_UP_CREATED,
                "scheduled a follow-up with " + client.getName() + " for " + dueFormat.format(req.dueAt())
                        + ": " + followUp.getTitle());
        return FollowUpDto.of(followUp);
    }

    @Transactional
    public FollowUpDto markDone(CurrentUser me, Long id) {
        FollowUp followUp = followUps.findWithRelations(id).orElseThrow(() -> ApiException.notFound("Follow-up"));
        Client client = clientService.loadAccessible(me, followUp.getClient().getId());
        if (!followUp.isDone()) {
            followUp.setDone(true);
            followUp.setCompletedAt(Instant.now());
            String late = followUp.getDueAt().isBefore(followUp.getCompletedAt().minusSeconds(3600)) ? " (late)" : "";
            events.record(users.getReferenceById(me.id()), client, EventType.FOLLOW_UP_DONE,
                    "completed follow-up with " + client.getName() + ": " + followUp.getTitle() + late);
        }
        return FollowUpDto.of(followUp);
    }
}
