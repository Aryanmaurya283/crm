package com.crm.web;

import com.crm.domain.Event;
import com.crm.dto.EventDto;
import com.crm.repo.EventRepository;
import com.crm.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** The activity feed: what happened, newest first. Live updates arrive over WebSocket; this serves history. */
@RestController
@RequestMapping("/api/events")
public class EventController {

    private static final int MAX_PAGE = 200;

    private final EventRepository events;

    public EventController(EventRepository events) {
        this.events = events;
    }

    /**
     * Admins see everyone's events (optionally one user's); marketing persons always get only their own.
     * For older pages pass the {@code createdAt} and {@code id} of the last event already loaded.
     */
    @GetMapping
    @Transactional(readOnly = true)
    public List<EventDto> list(@AuthenticationPrincipal CurrentUser me,
                               @RequestParam(required = false) Long userId,
                               @RequestParam(defaultValue = "50") int limit,
                               @RequestParam(required = false) Instant beforeTime,
                               @RequestParam(required = false) Long beforeId) {
        PageRequest page = PageRequest.of(0, Math.min(Math.max(limit, 1), MAX_PAGE));
        Long actor = me.isAdmin() ? userId : me.id();
        boolean older = beforeTime != null && beforeId != null;

        List<Event> result;
        if (actor == null) {
            result = older ? events.findOlder(beforeTime, beforeId, page) : events.findLatest(page);
        } else {
            result = older ? events.findOlderByActor(actor, beforeTime, beforeId, page) : events.findLatestByActor(actor, page);
        }
        return result.stream().map(EventDto::of).toList();
    }
}
