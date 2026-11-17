package com.crm.activity;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.Ownership;
import com.crm.sales.Records;
import com.crm.sales.Records.Links;
import com.crm.sales.SalesRecord;
import com.crm.shared.Text;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.persistence.JpqlQuery;
import com.crm.shared.web.ApiException;
import com.crm.shared.web.CursorPage;
import com.crm.shared.web.CursorPage.Cursor;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class TaskService {

    private final TaskRepository tasks;
    private final Records records;
    private final AccessScopes scopes;
    private final Ownership ownership;
    private final CurrentTenant tenant;
    private final EventLog events;
    private final EntityManager em;

    public TaskService(TaskRepository tasks, Records records, AccessScopes scopes, Ownership ownership,
                       CurrentTenant tenant, EventLog events, EntityManager em) {
        this.tasks = tasks;
        this.records = records;
        this.scopes = scopes;
        this.ownership = ownership;
        this.tenant = tenant;
        this.events = events;
        this.em = em;
    }

    /** The whole follow-up is replaced on update, and {@code version} must match the copy edited. */
    public record TaskInput(Integer version,
                            @NotBlank @Size(max = 255) String title,
                            @NotNull Instant dueAt,
                            @Size(max = 20000) String notes,
                            Long assigneeId,
                            Long accountId,
                            Long contactId,
                            Long dealId) {}

    /**
     * Which follow-ups to list. "Today" means today in the company's time zone, not the server's:
     * the server runs in UTC, but a team in India starts its day 5.5 hours earlier.
     */
    public enum View { OPEN, OVERDUE, TODAY, UPCOMING, DONE }

    public record ListFilter(View view, Long assigneeId, Long accountId, Long contactId, Long dealId, String cursor,
                             Integer limit) {}

    @Transactional(readOnly = true)
    public CursorPage<TaskView> list(CurrentUser me, ListFilter f) {
        AccessScope scope = scopes.of(me);
        View view = f.view() == null ? View.OPEN : f.view();
        int size = CursorPage.size(f.limit());
        Instant now = SalesRecord.now();
        JpqlQuery query = new JpqlQuery("select t from Task t").where("t.deletedAt is null")
                .whereIfPresent(f.assigneeId(), "t.assigneeId = :assigneeId", "assigneeId");
        if (f.accountId() != null) {
            records.account(scope, f.accountId());
            query.where("t.accountId = :accountId", "accountId", f.accountId());
        } else if (f.contactId() != null) {
            records.contact(scope, f.contactId());
            query.where("t.contactId = :contactId", "contactId", f.contactId());
        } else if (f.dealId() != null) {
            records.deal(scope, f.dealId());
            query.where("t.dealId = :dealId", "dealId", f.dealId());
        } else if (!scope.all()) {
            query.where("t.assigneeId in :scope", "scope", scope.userIds());
        }

        ZoneId zone = tenant.zone();
        Instant startOfTomorrow = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant();
        switch (view) {
            case OPEN -> query.where("t.completedAt is null");
            case OVERDUE -> query.where("t.completedAt is null and t.dueAt < :now", "now", now);
            case TODAY -> query.where("t.completedAt is null and t.dueAt < :tomorrow", "tomorrow", startOfTomorrow);
            case UPCOMING -> query.where("t.completedAt is null and t.dueAt >= :tomorrow", "tomorrow", startOfTomorrow);
            case DONE -> query.where("t.completedAt is not null");
        }

        Cursor after = Cursor.decode(f.cursor());
        List<Task> rows;
        if (view == View.DONE) {
            if (after != null) {
                query.where("(t.completedAt < :at or (t.completedAt = :at and t.id < :id))", "at", after.at()).param("id", after.id());
            }
            rows = query.fetch(em, Task.class, "t.completedAt desc, t.id desc", size + 1);
        } else {
            if (after != null) {
                query.where("(t.dueAt > :at or (t.dueAt = :at and t.id > :id))", "at", after.at()).param("id", after.id());
            }
            rows = query.fetch(em, Task.class, "t.dueAt asc, t.id asc", size + 1);
        }
        Names names = names(rows);
        return CursorPage.of(rows, size,
                t -> new Cursor(view == View.DONE ? t.getCompletedAt() : t.getDueAt(), t.getId()),
                t -> names.view(t, now));
    }

    @Transactional(readOnly = true)
    public TaskView get(CurrentUser me, long id) {
        Task task = visible(me, id);
        return names(List.of(task)).view(task, SalesRecord.now());
    }

    public TaskView create(CurrentUser me, TaskInput in) {
        AccessScope scope = scopes.of(me);
        long assignee = ownership.resolve(me, scope, in.assigneeId(), null);
        Links links = records.resolve(scope, in.accountId(), in.contactId(), in.dealId());
        Task task = new Task(in.title().trim(), in.dueAt().truncatedTo(ChronoUnit.MICROS), assignee, me.id());
        task.setNotes(Text.clean(in.notes()));
        task.link(links.accountId(), links.contactId(), links.dealId());
        tasks.saveAndFlush(task);

        Map<String, Object> payload = new HashMap<>(Map.of("title", task.getTitle(), "dueAt", task.getDueAt().toString(),
                "assigneeId", assignee));
        if (links.dealId() != null) {
            payload.put("dealId", links.dealId());
        }
        events.record(EventType.TASK_CREATED, EntityType.TASK, task.getId(), me.id(), payload);
        return names(List.of(task)).view(task, SalesRecord.now());
    }

    public TaskView update(CurrentUser me, long id, TaskInput in) {
        AccessScope scope = scopes.of(me);
        Task task = visible(me, id);
        task.checkVersion(in.version());
        long assignee = ownership.resolve(me, scope, in.assigneeId(), task.getAssigneeId());
        Links links = sameLinks(task, in) ? new Links(task.getAccountId(), task.getContactId(), task.getDealId())
                : records.resolve(scope, in.accountId(), in.contactId(), in.dealId());

        Changes changes = new Changes();
        task.setTitle(changes.track("title", task.getTitle(), in.title().trim()));
        task.setNotes(changes.track("notes", task.getNotes(), Text.clean(in.notes())));
        task.setDueAt(changes.track("dueAt", task.getDueAt(), in.dueAt().truncatedTo(ChronoUnit.MICROS)));
        task.setAssigneeId(changes.track("assigneeId", task.getAssigneeId(), assignee));
        changes.track("accountId", task.getAccountId(), links.accountId());
        changes.track("contactId", task.getContactId(), links.contactId());
        changes.track("dealId", task.getDealId(), links.dealId());
        task.link(links.accountId(), links.contactId(), links.dealId());
        if (!changes.isEmpty()) {
            tasks.flush();
            events.record(EventType.TASK_UPDATED, EntityType.TASK, id, me.id(), changes.asPayload());
        }
        return names(List.of(task)).view(task, SalesRecord.now());
    }

    /** Idempotent: completing a completed follow-up changes nothing (double clicks, retries). */
    public TaskView complete(CurrentUser me, long id) {
        Task task = visible(me, id);
        if (!task.isDone()) {
            task.complete();
            tasks.flush();
            events.record(EventType.TASK_COMPLETED, EntityType.TASK, id, me.id(), Map.of("title", task.getTitle()));
        }
        return names(List.of(task)).view(task, SalesRecord.now());
    }

    public TaskView reopen(CurrentUser me, long id) {
        Task task = visible(me, id);
        if (task.isDone()) {
            task.reopen();
            tasks.flush();
            events.record(EventType.TASK_REOPENED, EntityType.TASK, id, me.id(), null);
        }
        return names(List.of(task)).view(task, SalesRecord.now());
    }

    public void delete(CurrentUser me, long id) {
        Task task = visible(me, id);
        task.delete();
        events.record(EventType.TASK_DELETED, EntityType.TASK, id, me.id(), Map.of("title", task.getTitle()));
    }

    /** Visible to whoever can see its assignee, or the record it is about. */
    private Task visible(CurrentUser me, long id) {
        AccessScope scope = scopes.of(me);
        return tasks.findById(id).filter(t -> !t.isDeleted())
                .filter(t -> scope.includes(t.getAssigneeId())
                        || records.anyVisible(scope, t.getAccountId(), t.getContactId(), t.getDealId()))
                .orElseThrow(() -> ApiException.notFound("Follow-up"));
    }

    /** Unchanged links are kept even if the record was deleted since; only new links are validated. */
    private static boolean sameLinks(Task t, TaskInput in) {
        return Objects.equals(t.getAccountId(), in.accountId())
                && Objects.equals(t.getContactId(), in.contactId())
                && Objects.equals(t.getDealId(), in.dealId());
    }

    private record Names(Map<Long, String> accounts, Map<Long, String> contacts, Map<Long, String> deals) {
        TaskView view(Task t, Instant now) {
            return TaskView.of(t, now, accounts.get(t.getAccountId()), contacts.get(t.getContactId()), deals.get(t.getDealId()));
        }
    }

    private Names names(List<Task> rows) {
        return new Names(records.accountNames(rows.stream().map(Task::getAccountId).toList()),
                records.contactNames(rows.stream().map(Task::getContactId).toList()),
                records.dealTitles(rows.stream().map(Task::getDealId).toList()));
    }
}
