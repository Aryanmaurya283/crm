package com.crm.activity;

import com.crm.activity.ActivityService.ActivityInput;
import com.crm.activity.ActivityService.ListFilter;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.web.CursorPage;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Calls, meetings, emails and notes. Newest first. */
@RestController
@RequestMapping("/api/v1/activities")
public class ActivityController {

    private final ActivityService service;

    public ActivityController(ActivityService service) {
        this.service = service;
    }

    /** Pass one of {@code accountId}, {@code contactId} or {@code dealId} for that record's timeline. */
    @GetMapping
    public CursorPage<ActivityView> list(@AuthenticationPrincipal CurrentUser me,
                                         @RequestParam(required = false) Long accountId,
                                         @RequestParam(required = false) Long contactId,
                                         @RequestParam(required = false) Long dealId,
                                         @RequestParam(required = false) Long userId,
                                         @RequestParam(required = false) ActivityType type,
                                         @RequestParam(required = false) String cursor,
                                         @RequestParam(required = false) Integer limit) {
        return service.list(me, new ListFilter(accountId, contactId, dealId, userId, type, cursor, limit));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ActivityView log(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody ActivityInput in) {
        return service.log(me, in);
    }

    @PutMapping("/{id}")
    public ActivityView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody ActivityInput in) {
        return service.update(me, id, in);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        service.delete(me, id);
    }
}
