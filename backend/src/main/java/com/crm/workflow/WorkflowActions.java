package com.crm.workflow;

import com.crm.integrations.webhook.WebhookPublisher;
import com.crm.live.email.EmailOutbox;
import com.crm.live.email.WorkingHours;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.workflow.Workflow.Action;
import com.crm.workflow.Workflow.Person;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Carries out a rule's actions for one deal, or (dry run) only says what it would do.
 *
 * <p>Every action is a database write in the caller's transaction: tasks and notes are rows,
 * emails and webhooks go into their outboxes. So a run is all-or-nothing, and a retried run never
 * does half its work twice. What a rule creates is marked with the rule's name, in the live feed
 * and the deal's timeline, so people can see a rule did it, not a colleague.
 */
@Component
public class WorkflowActions {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a");

    private final JdbcTemplate jdbc;
    private final EventLog events;
    private final EmailOutbox outbox;
    private final WebhookPublisher webhooks;
    private final JsonMapper json;
    private final String publicUrl;

    public WorkflowActions(JdbcTemplate jdbc, EventLog events, EmailOutbox outbox, WebhookPublisher webhooks, JsonMapper json,
                           @Value("${app.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.events = events;
        this.outbox = outbox;
        this.webhooks = webhooks;
        this.json = json;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    private record Company(String name, String slug, ZoneId zone, Locale locale, WorkingHours hours) {}

    record User(long id, String name, String email) {}

    /** Runs (or with {@code dryRun}, describes) every action in order; returns one line per action. */
    List<String> run(Workflow w, DealContext deal, long runId, boolean dryRun) {
        Company company = company(w.tenantId());
        List<String> lines = new ArrayList<>();
        DealContext current = deal;
        for (int i = 0; i < w.actions().size(); i++) {
            Action a = w.actions().get(i);
            Map<String, String> values = current.placeholders(w.name(), company.locale(), publicUrl);
            switch (a.type()) {
                case CREATE_TASK -> lines.add(createTask(w, current, a, values, company, dryRun));
                case SEND_EMAIL -> lines.add(sendEmail(w, current, a, values, company, runId, i, dryRun));
                case ASSIGN_OWNER -> {
                    Assigned assigned = assign(w, current, a, dryRun);
                    lines.add(assigned.line());
                    current = assigned.deal();
                }
                case ADD_NOTE -> lines.add(addNote(w, current, a, values, dryRun));
                case SEND_WEBHOOK -> lines.add(sendWebhook(w, current, a, company, runId, dryRun));
            }
        }
        return lines;
    }

    // --- Tasks ------------------------------------------------------------------------------------

    private String createTask(Workflow w, DealContext deal, Action a, Map<String, String> values, Company company, boolean dryRun) {
        User assignee = taskAssignee(w, deal, a);
        int hours = a.dueInHours() == null ? 0 : a.dueInHours();
        Instant due = company.hours().plusWorkingMinutes(Instant.now(), hours * 60L);
        String title = EmailOutbox.oneLine(Workflow.fill(a.title(), values), 255);
        String line = "Task \"" + title + "\" for " + assignee.name() + ", due " + due.atZone(company.zone())
                .format(WHEN.withLocale(company.locale()));
        if (dryRun) {
            return "Would create: " + line;
        }
        Long id = jdbc.queryForObject("""
                INSERT INTO tasks (tenant_id, assignee_id, created_by, deal_id, due_at, title, notes)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, w.tenantId(), assignee.id(), w.createdBy(), deal.dealId(), Timestamp.from(due), title,
                "Created by the workflow \"" + w.name() + "\".");
        Map<String, Object> payload = automated(w, assignee.id());
        payload.put("title", title);
        payload.put("dueAt", due.toString());
        payload.put("dealId", deal.dealId());
        events.recordFor(w.tenantId(), EventType.TASK_CREATED, EntityType.TASK, id, null, payload);
        return "Created: " + line;
    }

    /** The owner, their manager, or a chosen person; falls back to the owner (or the rule's author) when that person is gone. */
    private User taskAssignee(Workflow w, DealContext deal, Action a) {
        User chosen = switch (a.assignee() == null ? Person.OWNER : a.assignee()) {
            case MANAGER -> deal.managerId() != null ? activeUser(w.tenantId(), deal.managerId()) : null;
            case USER -> a.userId() != null ? activeUser(w.tenantId(), a.userId()) : null;
            default -> activeUser(w.tenantId(), deal.ownerId());
        };
        if (chosen == null) {
            chosen = activeUser(w.tenantId(), deal.ownerId());
        }
        return chosen != null ? chosen : activeUser(w.tenantId(), w.createdBy());
    }

    // --- Email ------------------------------------------------------------------------------------

    private String sendEmail(Workflow w, DealContext deal, Action a, Map<String, String> values, Company company, long runId,
                             int index, boolean dryRun) {
        Map<Long, User> to = new LinkedHashMap<>();
        for (Person p : a.recipients() == null ? List.<Person>of() : a.recipients()) {
            switch (p) {
                case OWNER -> add(to, activeUser(w.tenantId(), deal.ownerId()));
                case MANAGER -> {
                    User manager = deal.managerId() == null ? null : activeUser(w.tenantId(), deal.managerId());
                    if (manager != null) {
                        add(to, manager);
                    } else {
                        admins(w.tenantId()).forEach(u -> add(to, u));
                    }
                }
                case ADMINS -> admins(w.tenantId()).forEach(u -> add(to, u));
                case USER -> { }
            }
        }
        for (Long id : a.userIds() == null ? List.<Long>of() : a.userIds()) {
            add(to, activeUser(w.tenantId(), id));
        }
        String subject = EmailOutbox.oneLine(Workflow.fill(a.subject(), values), 200);
        if (to.isEmpty()) {
            return "Skipped email \"" + subject + "\": nobody to send it to";
        }
        String names = to.values().stream().map(User::name).collect(Collectors.joining(", "));
        if (dryRun) {
            return "Would email " + names + ": \"" + subject + "\"";
        }
        String body = Workflow.fill(a.body(), values) + "\n\n--\nSent by the Pipewise workflow \"" + w.name() + "\" ("
                + company.name() + "). Admins can change it under Workflows.";
        for (User u : to.values()) {
            outbox.enqueue(w.tenantId(), u.id(), u.email(), subject, body, "wf:" + runId + ":" + index + ":" + u.id());
        }
        return "Emailed " + names + ": \"" + subject + "\"";
    }

    private static void add(Map<Long, User> to, User u) {
        if (u != null) {
            to.putIfAbsent(u.id(), u);
        }
    }

    // --- Assignment -------------------------------------------------------------------------------

    private record Assigned(String line, DealContext deal) {}

    /**
     * Shares deals between chosen people: in turn (round robin), or to whoever has the fewest open
     * deals (balances workload when people start with different loads). Inactive people are skipped.
     */
    private Assigned assign(Workflow w, DealContext deal, Action a, boolean dryRun) {
        List<Long> pool = a.userIds() == null ? List.of() : jdbc.queryForList(
                "SELECT id FROM users WHERE tenant_id = ? AND active AND id = ANY (?) ORDER BY id",
                Long.class, w.tenantId(), a.userIds().toArray(Long[]::new));
        if (pool.isEmpty()) {
            return new Assigned("Skipped assigning: none of the chosen people is active", deal);
        }
        long chosen;
        if (a.assignMode() == Workflow.AssignMode.FEWEST_OPEN_DEALS) {
            chosen = jdbc.queryForObject("""
                    SELECT u.id FROM unnest(?::bigint[]) AS u(id)
                    LEFT JOIN deals d ON d.owner_id = u.id AND d.closed_at IS NULL AND d.deleted_at IS NULL AND d.id <> ?
                    GROUP BY u.id ORDER BY count(d.id), u.id LIMIT 1
                    """, Long.class, pool.toArray(Long[]::new), deal.dealId());
        } else {
            Integer turn = dryRun
                    ? jdbc.queryForList("SELECT round_robin FROM workflows WHERE id = ?", Integer.class, w.id()).stream().findFirst().orElse(0)
                    : jdbc.queryForObject("UPDATE workflows SET round_robin = round_robin + 1 WHERE id = ? RETURNING round_robin - 1",
                            Integer.class, w.id());
            chosen = pool.get(Math.floorMod(turn == null ? 0 : turn, pool.size()));
        }
        User user = activeUser(w.tenantId(), chosen);
        if (chosen == deal.ownerId()) {
            return new Assigned((dryRun ? "Would keep " : "Kept ") + user.name() + " as owner (their turn)", deal);
        }
        if (dryRun) {
            return new Assigned("Would give the deal to " + user.name() + " (now " + deal.owner() + ")", deal.withOwner(
                    user.id(), user.name(), deal.teamId(), deal.managerId()));
        }
        jdbc.update("UPDATE deals SET owner_id = ?, version = version + 1, updated_at = now() WHERE id = ?", chosen, deal.dealId());
        Map<String, Object> payload = automated(w, chosen);
        payload.put("from", deal.ownerId());
        payload.put("to", chosen);
        events.recordFor(w.tenantId(), EventType.DEAL_REASSIGNED, EntityType.DEAL, deal.dealId(), null, payload);
        Map<String, Object> team = jdbc.queryForMap(
                "SELECT u.team_id, t.manager_id FROM users u LEFT JOIN teams t ON t.id = u.team_id WHERE u.id = ?", chosen);
        return new Assigned("Gave the deal to " + user.name() + " (was " + deal.owner() + ")",
                deal.withOwner(chosen, user.name(), (Long) team.get("team_id"), (Long) team.get("manager_id")));
    }

    // --- Notes and webhooks -----------------------------------------------------------------------

    private String addNote(Workflow w, DealContext deal, Action a, Map<String, String> values, boolean dryRun) {
        String text = Workflow.fill(a.body(), values).trim();
        String shown = EmailOutbox.oneLine(text, 80);
        if (dryRun) {
            return "Would add the note \"" + shown + "\"";
        }
        Long id = jdbc.queryForObject("""
                INSERT INTO activities (tenant_id, user_id, deal_id, occurred_at, type, body, workflow_id)
                VALUES (?, ?, ?, now(), 'NOTE', ?, ?) RETURNING id
                """, Long.class, w.tenantId(), w.createdBy(), deal.dealId(), "[Workflow: " + w.name() + "] " + text, w.id());
        Map<String, Object> payload = automated(w, deal.ownerId());
        payload.put("type", "NOTE");
        payload.put("dealId", deal.dealId());
        events.recordFor(w.tenantId(), EventType.ACTIVITY_LOGGED, EntityType.ACTIVITY, id, null, payload);
        return "Added the note \"" + shown + "\"";
    }

    private String sendWebhook(Workflow w, DealContext deal, Action a, Company company, long runId, boolean dryRun) {
        List<Map<String, Object>> endpoint = jdbc.queryForList(
                "SELECT url, active FROM webhook_endpoints WHERE id = ? AND tenant_id = ?", a.endpointId(), w.tenantId());
        if (endpoint.isEmpty()) {
            return "Skipped the webhook: it was deleted";
        }
        String url = (String) endpoint.get(0).get("url");
        if (!Boolean.TRUE.equals(endpoint.get(0).get("active"))) {
            return "Skipped the webhook to " + url + ": it is switched off";
        }
        if (dryRun) {
            return "Would send workflow.triggered to " + url;
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", "wf-" + runId);
        envelope.put("type", "workflow.triggered");
        envelope.put("createdAt", Instant.now().toString());
        envelope.put("workspace", company.slug());
        envelope.put("actor", null);
        envelope.put("data", Map.of("workflow", Map.of("id", w.id(), "name", w.name(), "trigger", w.trigger().name()),
                "deal", webhooks.deal(deal.dealId())));
        jdbc.update("""
                INSERT INTO webhook_deliveries (endpoint_id, tenant_id, event_type, payload) VALUES (?, ?, 'workflow.triggered', ?)
                """, a.endpointId(), w.tenantId(), json.writeValueAsString(envelope));
        return "Queued a webhook to " + url;
    }

    // --- Helpers ----------------------------------------------------------------------------------

    /** Marks an event as done by a rule (feed: "Workflow "X" ..."); assigneeId decides who may see it. */
    private static Map<String, Object> automated(Workflow w, long assigneeId) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("workflow", w.name());
        payload.put("workflowId", w.id());
        payload.put("assigneeId", assigneeId);
        return payload;
    }

    private User activeUser(int tenantId, long id) {
        return jdbc.query("SELECT id, name, email FROM users WHERE id = ? AND tenant_id = ? AND active",
                (rs, i) -> new User(rs.getLong("id"), rs.getString("name"), rs.getString("email")), id, tenantId)
                .stream().findFirst().orElse(null);
    }

    private List<User> admins(int tenantId) {
        return jdbc.query("SELECT id, name, email FROM users WHERE tenant_id = ? AND role = 'ADMIN' AND active ORDER BY id",
                (rs, i) -> new User(rs.getLong("id"), rs.getString("name"), rs.getString("email")), tenantId);
    }

    private Company company(int tenantId) {
        return jdbc.queryForObject("SELECT name, slug, timezone, locale FROM tenants WHERE id = ?",
                (rs, i) -> {
                    ZoneId zone = ZoneId.of(rs.getString("timezone"));
                    return new Company(rs.getString("name"), rs.getString("slug"), zone,
                            Locale.forLanguageTag(rs.getString("locale")), WorkingHours.of(jdbc, tenantId));
                }, tenantId);
    }
}
