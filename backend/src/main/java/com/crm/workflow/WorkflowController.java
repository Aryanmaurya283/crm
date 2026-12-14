package com.crm.workflow;

import com.crm.identity.security.CurrentUser;
import com.crm.shared.Money;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import com.crm.workflow.Workflow.Action;
import com.crm.workflow.Workflow.ActionType;
import com.crm.workflow.Workflow.AssignMode;
import com.crm.workflow.Workflow.Condition;
import com.crm.workflow.Workflow.Field;
import com.crm.workflow.Workflow.Op;
import com.crm.workflow.Workflow.Person;
import com.crm.workflow.Workflow.Trigger;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admins build rules here. Everything an admin can get wrong is checked when saving (a person who
 * left, a typo in a {{placeholder}}, a condition that cannot apply to the trigger), and "preview"
 * shows exactly what a rule would do to a real deal before it is switched on.
 */
@RestController
@RequestMapping("/api/v1/admin/workflows")
@PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
@Transactional
public class WorkflowController {

    static final int MAX_RULES = 25;
    static final int MAX_CONDITIONS = 10;
    static final int MAX_ACTIONS = 5;

    private final JdbcTemplate jdbc;
    private final WorkflowStore store;
    private final WorkflowActions actions;
    private final EventLog events;

    public WorkflowController(JdbcTemplate jdbc, WorkflowStore store, WorkflowActions actions, EventLog events) {
        this.jdbc = jdbc;
        this.store = store;
        this.actions = actions;
        this.events = events;
    }

    public record WorkflowInput(@NotBlank @Size(max = 120) String name, @Size(max = 500) String description,
                                @NotNull Trigger trigger, Integer idleDays, List<Condition> conditions,
                                List<Action> actions, Boolean active) {}

    public record WorkflowView(int id, String name, String description, Trigger trigger, Integer idleDays,
                               List<Condition> conditions, List<Action> actions, boolean active, String pausedReason,
                               List<String> summary, Instant createdAt, Instant lastRunAt, long runs7d, long failed7d,
                               int throttled) {}

    public record RunView(long id, long dealId, String deal, String status, int attempts, Instant createdAt,
                          Instant finishedAt, List<String> result, String error, Map<String, Object> context) {}

    public record PreviewRequest(@NotNull @Valid WorkflowInput workflow, @NotNull Long dealId) {}

    public record ConditionCheck(String text, boolean passed) {}

    public record Preview(String deal, boolean matches, List<ConditionCheck> conditions, List<String> actions) {}

    // --- Rules ------------------------------------------------------------------------------------

    @GetMapping
    @Transactional(readOnly = true)
    public List<WorkflowView> list() {
        Names names = names();
        return jdbc.query("""
                SELECT w.id, w.name, w.description, w.trigger, w.idle_days, w.active, w.paused_reason, w.created_at,
                       w.last_run_at, w.throttled,
                       (SELECT count(*) FROM workflow_runs r WHERE r.workflow_id = w.id AND r.created_at > now() - INTERVAL '7 days') AS runs,
                       (SELECT count(*) FROM workflow_runs r WHERE r.workflow_id = w.id AND r.status = 'FAILED'
                          AND r.created_at > now() - INTERVAL '7 days') AS failed
                FROM workflows w WHERE w.tenant_id = ? ORDER BY w.id
                """,
                (rs, i) -> {
                    Workflow w;
                    List<String> summary;
                    try {
                        w = store.get(rs.getInt("id"));
                        summary = summary(w, names);
                    } catch (RuntimeException e) {
                        // One unreadable rule (e.g. an action type a newer version removed) must not hide the others
                        w = new Workflow(rs.getInt("id"), TenantContext.require(), 0, rs.getString("name"),
                                Trigger.valueOf(rs.getString("trigger")), (Integer) rs.getObject("idle_days"), List.of(), List.of(),
                                rs.getBoolean("active"));
                        summary = List.of("This rule cannot be read any more. Open it, set its actions again and save.");
                    }
                    return new WorkflowView(w.id(), w.name(), rs.getString("description"), w.trigger(), w.idleDays(),
                            w.conditions(), w.actions(), w.active(), rs.getString("paused_reason"), summary,
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("last_run_at") == null ? null : rs.getTimestamp("last_run_at").toInstant(),
                            rs.getLong("runs"), rs.getLong("failed"), rs.getInt("throttled"));
                },
                TenantContext.require());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkflowView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody WorkflowInput in) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM workflows WHERE tenant_id = ?", Integer.class, TenantContext.require());
        if (count != null && count >= MAX_RULES) {
            throw ApiException.badRequest("TOO_MANY", "A company can have at most " + MAX_RULES + " workflows. Delete unused ones first.");
        }
        Clean c = clean(in);
        Integer id = jdbc.queryForObject("""
                INSERT INTO workflows (tenant_id, created_by, name, description, trigger, idle_days, conditions, actions, active)
                VALUES (?, ?, ?, ?, CAST(? AS workflow_trigger), ?, CAST(? AS jsonb), CAST(? AS jsonb), ?) RETURNING id
                """, Integer.class, TenantContext.require(), me.id(), in.name().trim(), blankToNull(in.description()),
                in.trigger().name(), c.idleDays(), store.conditionsJson(c.conditions()), store.actionsJson(c.actions()),
                in.active() == null || in.active());
        audit(me, "created", id, in.name());
        return view(id);
    }

    @PutMapping("/{id}")
    public WorkflowView update(@AuthenticationPrincipal CurrentUser me, @PathVariable int id, @Valid @RequestBody WorkflowInput in) {
        // Only the on/off state is needed: saving must work even for a rule that can no longer be read
        boolean wasActive = jdbc.query("SELECT active FROM workflows WHERE id = ? AND tenant_id = ?",
                (rs, i) -> rs.getBoolean(1), id, TenantContext.require()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Workflow"));
        Clean c = clean(in);
        boolean active = in.active() == null ? wasActive : in.active();
        jdbc.update("""
                UPDATE workflows SET name = ?, description = ?, trigger = CAST(? AS workflow_trigger), idle_days = ?,
                       conditions = CAST(? AS jsonb), actions = CAST(? AS jsonb), active = ?, updated_at = now(),
                       paused_reason = CASE WHEN ? THEN NULL ELSE paused_reason END,
                       consecutive_failures = CASE WHEN ? THEN 0 ELSE consecutive_failures END,
                       throttled = CASE WHEN ? THEN 0 ELSE throttled END
                WHERE id = ?
                """, in.name().trim(), blankToNull(in.description()), in.trigger().name(), c.idleDays(),
                store.conditionsJson(c.conditions()), store.actionsJson(c.actions()), active, active, active && !wasActive,
                active && !wasActive, id);
        audit(me, active ? "updated" : "updated (off)", id, in.name());
        return view(id);
    }

    /** Deletes the rule and its run log. Switching it off keeps the log. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable int id) {
        String name = jdbc.query("SELECT name FROM workflows WHERE id = ? AND tenant_id = ?", (rs, i) -> rs.getString(1), id,
                TenantContext.require()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Workflow"));
        jdbc.update("DELETE FROM workflows WHERE id = ?", id);
        audit(me, "deleted", id, name);
    }

    // --- Preview, runs ----------------------------------------------------------------------------

    /**
     * What the rule (saved or not) would do to this deal right now: which conditions pass and the
     * actions it would take, with names and texts filled in. Changes nothing.
     */
    @PostMapping("/preview")
    @Transactional(readOnly = true)
    public Preview preview(@Valid @RequestBody PreviewRequest req) {
        Clean c = clean(req.workflow());
        Integer tenant = jdbc.query("SELECT tenant_id FROM deals WHERE id = ? AND deleted_at IS NULL",
                (rs, i) -> rs.getInt(1), req.dealId()).stream().findFirst().orElse(null);
        if (tenant == null || tenant != TenantContext.require()) {
            throw ApiException.notFound("Deal");
        }
        Integer from = req.workflow().trigger() == Trigger.DEAL_STAGE_CHANGED
                ? jdbc.query("SELECT from_stage_id FROM deal_stage_changes WHERE deal_id = ? ORDER BY changed_at DESC, id DESC LIMIT 1",
                        (rs, i) -> (Integer) rs.getObject(1), req.dealId()).stream().findFirst().orElse(null)
                : null;
        DealContext deal = DealContext.load(jdbc, req.dealId(), from, c.idleDays()).orElseThrow(() -> ApiException.notFound("Deal"));
        Workflow rule = new Workflow(0, TenantContext.require(), 0, req.workflow().name(), req.workflow().trigger(), c.idleDays(),
                c.conditions(), c.actions(), true);
        Names names = names();
        List<ConditionCheck> checks = c.conditions().stream()
                .map(cond -> new ConditionCheck(describe(cond, names), deal.matches(cond))).toList();
        boolean matches = checks.stream().allMatch(ConditionCheck::passed);
        // A new rule has no id yet: describe its assignment from the first person in turn
        Workflow forActions = rule.id() == 0 ? new Workflow(-1, rule.tenantId(), firstAdmin(), rule.name(), rule.trigger(),
                rule.idleDays(), rule.conditions(), rule.actions(), true) : rule;
        return new Preview(deal.title(), matches, checks, actions.run(forActions, deal, 0, true));
    }

    @GetMapping("/{id}/runs")
    @Transactional(readOnly = true)
    public List<RunView> runs(@PathVariable int id) {
        jdbc.query("SELECT 1 FROM workflows WHERE id = ? AND tenant_id = ?", (rs, i) -> 1, id, TenantContext.require())
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Workflow"));
        return jdbc.query("""
                SELECT r.id, r.deal_id, d.title, r.status, r.attempts, r.created_at, r.finished_at, r.result, r.error, r.context
                FROM workflow_runs r JOIN deals d ON d.id = r.deal_id
                WHERE r.workflow_id = ? ORDER BY r.id DESC LIMIT 50
                """,
                (rs, i) -> new RunView(rs.getLong("id"), rs.getLong("deal_id"), rs.getString("title"), rs.getString("status"),
                        rs.getInt("attempts"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("finished_at") == null ? null : rs.getTimestamp("finished_at").toInstant(),
                        store.stringList(rs.getString("result")), rs.getString("error"), store.map(rs.getString("context"))),
                id);
    }

    /** Runs a failed run again (e.g. after fixing the rule). */
    @PostMapping("/runs/{runId}/retry")
    public Map<String, Object> retry(@PathVariable long runId) {
        int n = jdbc.update("""
                UPDATE workflow_runs SET status = 'PENDING', attempts = 0, next_attempt_at = now(), error = NULL
                WHERE id = ? AND tenant_id = ? AND status = 'FAILED'
                """, runId, TenantContext.require());
        if (n == 0) {
            throw ApiException.badRequest("NOT_FAILED", "Only failed runs can be retried.");
        }
        return Map.of("queued", true);
    }

    // --- Validation -------------------------------------------------------------------------------

    private record Clean(Integer idleDays, List<Condition> conditions, List<Action> actions) {}

    /** Checks a rule and fills defaults; throws a 400 an admin can act on. */
    private Clean clean(WorkflowInput in) {
        int tenant = TenantContext.require();
        Integer idle = null;
        if (in.trigger() == Trigger.DEAL_IDLE) {
            if (in.idleDays() == null || in.idleDays() < 1 || in.idleDays() > 365) {
                throw bad("Choose after how many days without activity (1 to 365).");
            }
            idle = in.idleDays();
        }
        List<Condition> conditions = in.conditions() == null ? List.of() : in.conditions();
        if (conditions.size() > MAX_CONDITIONS) {
            throw bad("At most " + MAX_CONDITIONS + " conditions.");
        }
        List<Condition> cleanConditions = new ArrayList<>();
        for (Condition c : conditions) {
            if (c == null || c.field() == null || c.op() == null) {
                throw bad("Every condition needs a field and a comparison.");
            }
            if (!c.field().appliesTo(in.trigger())) {
                throw bad("The condition on " + label(c.field()) + " does not apply to this trigger.");
            }
            if (c.field() == Field.AMOUNT) {
                if ((c.op() != Op.AT_LEAST && c.op() != Op.AT_MOST) || c.amountMinor() == null || c.amountMinor() < 0) {
                    throw bad("An amount condition needs \"at least\" or \"at most\" and an amount.");
                }
                cleanConditions.add(new Condition(Field.AMOUNT, c.op(), c.amountMinor(), null));
            } else {
                if ((c.op() != Op.IS_ANY_OF && c.op() != Op.IS_NONE_OF) || c.ids() == null || c.ids().isEmpty() || c.ids().size() > 50) {
                    throw bad("Choose at least one value for the condition on " + label(c.field()) + ".");
                }
                List<Long> ids = List.copyOf(new LinkedHashSet<>(c.ids()));
                requireIds(tenant, table(c.field()), ids, label(c.field()));
                cleanConditions.add(new Condition(c.field(), c.op(), null, ids));
            }
        }
        List<Action> in_actions = in.actions() == null ? List.of() : in.actions();
        if (in_actions.isEmpty() || in_actions.size() > MAX_ACTIONS) {
            throw bad("A workflow needs 1 to " + MAX_ACTIONS + " actions.");
        }
        if (in_actions.stream().filter(a -> a != null && a.type() == ActionType.ASSIGN_OWNER).count() > 1) {
            throw bad("Assign the owner once per workflow.");
        }
        List<Action> cleanActions = new ArrayList<>();
        for (Action a : in_actions) {
            if (a == null || a.type() == null) {
                throw bad("Every action needs a type.");
            }
            cleanActions.add(switch (a.type()) {
                case CREATE_TASK -> {
                    text(a.title(), 200, "The task needs a title");
                    int due = a.dueInHours() == null ? 24 : a.dueInHours();
                    if (due < 0 || due > 720) {
                        throw bad("A task is due 0 to 720 working hours later.");
                    }
                    Person who = a.assignee() == null ? Person.OWNER : a.assignee();
                    if (who == Person.ADMINS) {
                        throw bad("A task is for one person: the owner, their manager, or someone chosen.");
                    }
                    if (who == Person.USER) {
                        if (a.userId() == null) {
                            throw bad("Choose who the task is for.");
                        }
                        requireIds(tenant, "users", List.of(a.userId()), "person");
                    }
                    yield new Action(ActionType.CREATE_TASK, a.title().trim(), due, who, who == Person.USER ? a.userId() : null,
                            null, null, null, null, null, null);
                }
                case SEND_EMAIL -> {
                    text(a.subject(), 200, "The email needs a subject");
                    text(a.body(), 5000, "The email needs a message");
                    List<Person> recipients = a.recipients() == null ? List.of()
                            : a.recipients().stream().filter(p -> p != null && p != Person.USER).distinct().toList();
                    List<Long> users = a.userIds() == null ? List.of() : List.copyOf(new LinkedHashSet<>(a.userIds()));
                    if (recipients.isEmpty() && users.isEmpty()) {
                        throw bad("Choose who gets the email.");
                    }
                    if (users.size() > 50) {
                        throw bad("At most 50 people per email.");
                    }
                    requireIds(tenant, "users", users, "person");
                    yield new Action(ActionType.SEND_EMAIL, null, null, null, null, recipients, users, a.subject().trim(),
                            a.body().trim(), null, null);
                }
                case ASSIGN_OWNER -> {
                    List<Long> users = a.userIds() == null ? List.of() : List.copyOf(new LinkedHashSet<>(a.userIds()));
                    if (users.isEmpty() || users.size() > 50) {
                        throw bad("Choose 1 to 50 people to share the deals between.");
                    }
                    requireIds(tenant, "users", users, "person");
                    yield new Action(ActionType.ASSIGN_OWNER, null, null, null, null, null, users, null, null,
                            a.assignMode() == null ? AssignMode.ROUND_ROBIN : a.assignMode(), null);
                }
                case ADD_NOTE -> {
                    text(a.body(), 2000, "The note needs some text");
                    yield new Action(ActionType.ADD_NOTE, null, null, null, null, null, null, null, a.body().trim(), null, null);
                }
                case SEND_WEBHOOK -> {
                    if (a.endpointId() == null) {
                        throw bad("Choose a webhook (set one up under Integrations first).");
                    }
                    requireIds(tenant, "webhook_endpoints", List.of(a.endpointId()), "webhook");
                    yield new Action(ActionType.SEND_WEBHOOK, null, null, null, null, null, null, null, null, null, a.endpointId());
                }
            });
        }
        return new Clean(idle, cleanConditions, cleanActions);
    }

    private static void text(String value, int max, String missing) {
        if (value == null || value.isBlank()) {
            throw bad(missing + ".");
        }
        if (value.length() > max) {
            throw bad(missing.replace("needs", "has") + " that is too long (at most " + max + " characters).");
        }
        List<String> unknown = Workflow.unknownPlaceholders(value);
        if (!unknown.isEmpty()) {
            throw bad("Unknown placeholder {{" + unknown.get(0) + "}}. Available: "
                    + Workflow.PLACEHOLDERS.stream().sorted().map(p -> "{{" + p + "}}").collect(Collectors.joining(" ")));
        }
    }

    /** Every id must belong to this company (and people must be active). */
    private void requireIds(int tenant, String table, List<Long> ids, String what) {
        if (ids.isEmpty()) {
            return;
        }
        String extra = table.equals("users") ? " AND active" : "";
        Integer found = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE tenant_id = ? AND id = ANY (?)" + extra,
                Integer.class, tenant, ids.toArray(Long[]::new));
        if (found == null || found != ids.size()) {
            throw bad("A chosen " + what + " no longer exists" + (table.equals("users") ? " or is deactivated" : "") + ".");
        }
    }

    private static String table(Field f) {
        return switch (f) {
            case STAGE, FROM_STAGE -> "pipeline_stages";
            case SOURCE -> "lead_sources";
            case OWNER -> "users";
            case TEAM -> "teams";
            case LOST_REASON -> "lost_reasons";
            case AMOUNT -> throw new IllegalArgumentException();
        };
    }

    private static ApiException bad(String message) {
        return ApiException.badRequest("INVALID_WORKFLOW", message);
    }

    // --- Plain-language summary -------------------------------------------------------------------

    private record Names(Map<String, Map<Long, String>> byTable, Map<Long, String> users, Map<Long, String> endpoints,
                         String currency, Locale locale) {}

    private Names names() {
        int tenant = TenantContext.require();
        Map<String, Map<Long, String>> byTable = new HashMap<>();
        for (String table : List.of("pipeline_stages", "lead_sources", "teams", "lost_reasons", "users")) {
            Map<Long, String> m = new HashMap<>();
            jdbc.query("SELECT id, name FROM " + table + " WHERE tenant_id = ?", rs -> {
                m.put(rs.getLong("id"), rs.getString("name"));
            }, tenant);
            byTable.put(table, m);
        }
        Map<Long, String> endpoints = new HashMap<>();
        jdbc.query("SELECT id, coalesce(description, url) AS name FROM webhook_endpoints WHERE tenant_id = ?",
                rs -> {
                    endpoints.put(rs.getLong("id"), rs.getString("name"));
                }, tenant);
        Map<String, Object> t = jdbc.queryForMap("SELECT currency, locale FROM tenants WHERE id = ?", tenant);
        return new Names(byTable, byTable.get("users"), endpoints, ((String) t.get("currency")).trim(),
                Locale.forLanguageTag((String) t.get("locale")));
    }

    /** "When a deal moves to another stage", "If amount is at least ₹5,00,000.00", "Then: ..." */
    private static List<String> summary(Workflow w, Names n) {
        List<String> lines = new ArrayList<>();
        lines.add("When " + switch (w.trigger()) {
            case DEAL_CREATED -> "a new deal is added";
            case DEAL_STAGE_CHANGED -> "a deal moves to another stage";
            case DEAL_WON -> "a deal is won";
            case DEAL_LOST -> "a deal is lost";
            case DEAL_IDLE -> "an open deal has no activity for " + w.idleDays() + (w.idleDays() == 1 ? " day" : " days");
            case SLA_BREACHED -> "a deal misses its SLA";
        });
        if (!w.conditions().isEmpty()) {
            lines.add("If " + w.conditions().stream().map(c -> describe(c, n)).collect(Collectors.joining(" and ")));
        }
        for (Action a : w.actions()) {
            lines.add("Then " + describe(a, n));
        }
        return lines;
    }

    private static String describe(Condition c, Names n) {
        if (c.field() == Field.AMOUNT) {
            return "amount is " + (c.op() == Op.AT_LEAST ? "at least " : "at most ") + Money.format(c.amountMinor(), n.currency(), n.locale());
        }
        Map<Long, String> names = n.byTable().get(table(c.field()));
        String values = c.ids().stream().map(id -> names.getOrDefault(id, "(removed)")).collect(Collectors.joining(" or "));
        return label(c.field()) + (c.op() == Op.IS_ANY_OF ? " is " : " is not ") + values;
    }

    private static String describe(Action a, Names n) {
        return switch (a.type()) {
            case CREATE_TASK -> "create the task \"" + a.title() + "\" for " + who(a.assignee(), a.userId(), n) + ", due in "
                    + a.dueInHours() + " working " + (a.dueInHours() == 1 ? "hour" : "hours");
            case SEND_EMAIL -> "email " + recipients(a, n) + ": \"" + a.subject() + "\"";
            case ASSIGN_OWNER -> "give the deal to " + (a.assignMode() == AssignMode.FEWEST_OPEN_DEALS
                    ? "whoever has the fewest open deals among " : "each in turn: ")
                    + a.userIds().stream().map(id -> n.users().getOrDefault(id, "(removed)")).collect(Collectors.joining(", "));
            case ADD_NOTE -> "add a note to the deal";
            case SEND_WEBHOOK -> "send a webhook to " + n.endpoints().getOrDefault(a.endpointId(), "(removed)");
        };
    }

    private static String who(Person p, Long userId, Names n) {
        return switch (p) {
            case OWNER -> "the owner";
            case MANAGER -> "the owner's manager";
            case ADMINS -> "the admins";
            case USER -> n.users().getOrDefault(userId, "(removed)");
        };
    }

    private static String recipients(Action a, Names n) {
        List<String> parts = new ArrayList<>();
        a.recipients().forEach(p -> parts.add(who(p, null, n)));
        a.userIds().forEach(id -> parts.add(n.users().getOrDefault(id, "(removed)")));
        return String.join(", ", parts);
    }

    private static String label(Field f) {
        return switch (f) {
            case AMOUNT -> "amount";
            case STAGE -> "stage";
            case FROM_STAGE -> "previous stage";
            case SOURCE -> "source";
            case OWNER -> "owner";
            case TEAM -> "owner's team";
            case LOST_REASON -> "lost reason";
        };
    }

    // --- Helpers ----------------------------------------------------------------------------------

    private WorkflowView view(int id) {
        return list().stream().filter(v -> v.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("Workflow"));
    }

    private long firstAdmin() {
        return jdbc.queryForObject("SELECT min(id) FROM users WHERE tenant_id = ? AND role = 'ADMIN'", Long.class, TenantContext.require());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void audit(CurrentUser me, String what, int id, String name) {
        events.record(EventType.SETTINGS_UPDATED, EntityType.TENANT, (long) TenantContext.require(), me.id(),
                Map.of("workflow", what, "workflowId", id, "name", name));
    }
}
