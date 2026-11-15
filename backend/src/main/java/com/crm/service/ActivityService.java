package com.crm.service;

import com.crm.domain.Activity;
import com.crm.domain.Client;
import com.crm.domain.EventType;
import com.crm.domain.User;
import com.crm.dto.ActivityDto;
import com.crm.dto.Requests;
import com.crm.live.EventService;
import com.crm.repo.ActivityRepository;
import com.crm.repo.UserRepository;
import com.crm.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActivityService {

    private final ActivityRepository activities;
    private final UserRepository users;
    private final ClientService clientService;
    private final EventService events;

    public ActivityService(ActivityRepository activities, UserRepository users, ClientService clientService,
                           EventService events) {
        this.activities = activities;
        this.users = users;
        this.clientService = clientService;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<ActivityDto> forClient(CurrentUser me, Long clientId) {
        clientService.loadAccessible(me, clientId);
        return activities.findByClient(clientId).stream().map(ActivityDto::of).toList();
    }

    @Transactional
    public ActivityDto log(CurrentUser me, Long clientId, Requests.LogActivity req) {
        Client client = clientService.loadAccessible(me, clientId);
        User actor = users.findById(me.id()).orElseThrow();
        Activity activity = new Activity();
        activity.setClient(client);
        activity.setUser(actor);
        activity.setType(req.type());
        activity.setDescription(req.description().trim());
        activity.setOccurredAt(req.occurredAt() == null ? Instant.now() : req.occurredAt());
        activities.save(activity);

        events.record(actor, client, EventType.ACTIVITY_LOGGED,
                "logged " + req.type().label() + " with " + client.getName() + ": " + truncate(activity.getDescription()));
        return ActivityDto.of(activity);
    }

    private static String truncate(String s) {
        String oneLine = s.replaceAll("\\s+", " ");
        return oneLine.length() <= 140 ? oneLine : oneLine.substring(0, 137) + "...";
    }
}
