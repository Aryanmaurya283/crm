package com.crm.activity;

import com.crm.activity.TaskService.ListFilter;
import com.crm.activity.TaskService.TaskInput;
import com.crm.activity.TaskService.View;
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

/** Follow-ups. Open ones are listed soonest-due first, done ones most recently completed first. */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final TaskService service;

    public TaskController(TaskService service) {
        this.service = service;
    }

    /** {@code view}: OPEN (default), OVERDUE, TODAY (due by end of today, including overdue), UPCOMING or DONE. */
    @GetMapping
    public CursorPage<TaskView> list(@AuthenticationPrincipal CurrentUser me,
                                     @RequestParam(required = false) View view,
                                     @RequestParam(required = false) Long assigneeId,
                                     @RequestParam(required = false) Long accountId,
                                     @RequestParam(required = false) Long contactId,
                                     @RequestParam(required = false) Long dealId,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(required = false) Integer limit) {
        return service.list(me, new ListFilter(view, assigneeId, accountId, contactId, dealId, cursor, limit));
    }

    @GetMapping("/{id}")
    public TaskView get(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.get(me, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TaskView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody TaskInput in) {
        return service.create(me, in);
    }

    @PutMapping("/{id}")
    public TaskView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody TaskInput in) {
        return service.update(me, id, in);
    }

    @PostMapping("/{id}/complete")
    public TaskView complete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.complete(me, id);
    }

    @PostMapping("/{id}/reopen")
    public TaskView reopen(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.reopen(me, id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        service.delete(me, id);
    }
}
