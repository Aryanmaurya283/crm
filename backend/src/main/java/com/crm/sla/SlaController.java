package com.crm.sla;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.security.CurrentUser;
import com.crm.live.email.WorkingHours;
import com.crm.sales.Records;
import com.crm.sales.settings.Lookups;
import com.crm.sales.settings.PipelineStage;
import com.crm.sales.settings.StageKind;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * SLA rules (admins), and how the team is doing against them (everyone, within what they may see:
 * a rep their own deals, a manager their team's, an admin everyone's).
 */
@RestController
@Transactional
public class SlaController {

    private final JdbcTemplate jdbc;
    private final Lookups lookups;
    private final AccessScopes scopes;
    private final Records records;
    private final SlaTimers timers;
    private final EventLog events;

    public SlaController(JdbcTemplate jdbc, Lookups lookups, AccessScopes scopes, Records records, SlaTimers timers,
                         EventLog events) {
        this.jdbc = jdbc;
        this.lookups = lookups;
        this.scopes = scopes;
        this.records = records;
        this.timers = timers;
        this.events = events;
    }

    // --- Policies ---------------------------------------------------------------------------------

    public record Policy(int id, int stageId, String stage, SlaKind kind, int targetMinutes, int warnPercent, boolean active,
                         String label, long running) {}

    public record NewPolicy(@NotNull Integer stageId, @NotNull SlaKind kind,
                            @NotNull @Min(1) @Max(525600) Integer targetMinutes, @Min(0) @Max(99) Integer warnPercent) {}

    public record PolicyUpdate(@NotNull @Min(1) @Max(525600) Integer targetMinutes, @Min(0) @Max(99) Integer warnPercent,
                               @NotNull Boolean active) {}

    @GetMapping("/api/v1/sla/policies")
    @Transactional(readOnly = true)
    public List<Policy> policies() {
        return jdbc.query("""
                SELECT p.id, p.stage_id, s.name AS stage, p.kind, p.target_minutes, p.warn_percent, p.active,
                       (SELECT count(*) FROM sla_timers t WHERE t.policy_id = p.id AND t.ended_at IS NULL) AS running
                FROM sla_policies p JOIN pipeline_stages s ON s.id = p.stage_id
                WHERE p.tenant_id = ? ORDER BY s.position, p.kind
                """,
                (rs, i) -> {
                    SlaKind kind = SlaKind.valueOf(rs.getString("kind"));
                    return new Policy(rs.getInt("id"), rs.getInt("stage_id"), rs.getString("stage"), kind,
                            rs.getInt("target_minutes"), rs.getInt("warn_percent"), rs.getBoolean("active"),
                            kind.describe(rs.getInt("target_minutes"), rs.getString("stage")), rs.getLong("running"));
                },
                TenantContext.require());
    }

    /** Applies at once: deals already in the stage get a timer starting now. */
    @PostMapping("/api/v1/admin/sla/policies")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    @ResponseStatus(HttpStatus.CREATED)
    public Policy create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewPolicy req) {
        PipelineStage stage = lookups.stage(req.stageId());
        if (stage.getKind() != StageKind.OPEN) {
            throw ApiException.badRequest("INVALID_STAGE", "SLAs apply to open stages; won and lost deals are finished.");
        }
        int warn = req.warnPercent() == null ? 80 : req.warnPercent();
        int tenantId = TenantContext.require();
        Integer id;
        try {
            id = jdbc.queryForObject("""
                    INSERT INTO sla_policies (tenant_id, stage_id, kind, target_minutes, warn_percent, created_by)
                    VALUES (?, ?, CAST(? AS sla_kind), ?, ?, ?) RETURNING id
                    """, Integer.class, tenantId, stage.getId(), req.kind().name(), req.targetMinutes(), warn, me.id());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("SLA_EXISTS", "This stage already has a rule of that kind; change it instead.");
        }
        startForDealsInStage(tenantId, id, stage.getId(), req.targetMinutes(), warn);
        audit(me, "created", id, req.kind().describe(req.targetMinutes(), stage.getName()));
        return policy(id);
    }

    /** A new time limit applies to timers started from now on; switching a rule off cancels its running timers. */
    @PutMapping("/api/v1/admin/sla/policies/{id}")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public Policy update(@AuthenticationPrincipal CurrentUser me, @PathVariable int id, @Valid @RequestBody PolicyUpdate req) {
        Policy before = policy(id);
        int warn = req.warnPercent() == null ? before.warnPercent() : req.warnPercent();
        jdbc.update("UPDATE sla_policies SET target_minutes = ?, warn_percent = ?, active = ? WHERE id = ?",
                req.targetMinutes(), warn, req.active(), id);
        if (before.active() && !req.active()) {
            jdbc.update("UPDATE sla_timers SET ended_at = now(), outcome = 'CANCELLED' WHERE policy_id = ? AND ended_at IS NULL", id);
        } else if (!before.active() && req.active()) {
            startForDealsInStage(TenantContext.require(), id, before.stageId(), req.targetMinutes(), warn);
        }
        audit(me, "updated", id, before.kind().describe(req.targetMinutes(), before.stage()) + (req.active() ? "" : " (off)"));
        return policy(id);
    }

    /** Removes the rule and its history; switch it off instead to keep the history in reports. */
    @DeleteMapping("/api/v1/admin/sla/policies/{id}")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable int id) {
        Policy before = policy(id);
        jdbc.update("DELETE FROM sla_policies WHERE id = ?", id);
        audit(me, "deleted", id, before.label());
    }

    private Policy policy(int id) {
        return policies().stream().filter(p -> p.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("SLA rule"));
    }

    private void startForDealsInStage(int tenantId, int policyId, int stageId, int targetMinutes, int warn) {
        WorkingHours hours = WorkingHours.of(jdbc, tenantId);
        Instant now = Instant.now();
        for (Long deal : jdbc.queryForList("""
                SELECT id FROM deals WHERE tenant_id = ? AND stage_id = ? AND deleted_at IS NULL AND closed_at IS NULL
                """, Long.class, tenantId, stageId)) {
            timers.start(tenantId, deal, policyId, targetMinutes, warn, hours, now);
        }
    }

    private void audit(CurrentUser me, String what, int id, String label) {
        events.record(EventType.SETTINGS_UPDATED, EntityType.TENANT, (long) TenantContext.require(), me.id(),
                Map.of("sla", what, "slaPolicyId", id, "rule", label));
    }

    // --- Timers -----------------------------------------------------------------------------------

    public enum Status { ON_TRACK, AT_RISK, BREACHED, MET, MISSED, CANCELLED }

    public record Timer(long id, long dealId, String deal, String account, long ownerId, String owner, SlaKind kind,
                        String label, Instant startedAt, Instant dueAt, Instant endedAt, Status status) {}

    /** Running timers, most urgent first: breached, then at risk, then on track. */
    @GetMapping("/api/v1/sla/open")
    @Transactional(readOnly = true)
    public List<Timer> open(@AuthenticationPrincipal CurrentUser me) {
        AccessScope scope = scopes.of(me);
        return timers("t.ended_at IS NULL AND (? OR t.owner_id = ANY (?))", "t.due_at", 200,
                scope.all(), scope.userIds().toArray(Long[]::new));
    }

    @GetMapping("/api/v1/deals/{id}/sla")
    @Transactional(readOnly = true)
    public List<Timer> forDeal(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        records.deal(scopes.of(me), id);
        return timers("t.deal_id = ?", "t.started_at DESC", 50, id);
    }

    private List<Timer> timers(String where, String order, int limit, Object... args) {
        List<Object> params = new ArrayList<>(List.of(TenantContext.require()));
        params.addAll(List.of(args));
        params.add(limit);
        Instant now = Instant.now();
        return jdbc.query("""
                SELECT t.id, t.deal_id, d.title, a.name AS account, t.owner_id, o.name AS owner, p.kind, p.target_minutes,
                       s.name AS stage, t.started_at, t.due_at, t.warn_at, t.ended_at, t.outcome
                FROM sla_timers t
                JOIN sla_policies p ON p.id = t.policy_id
                JOIN pipeline_stages s ON s.id = p.stage_id
                JOIN deals d ON d.id = t.deal_id
                JOIN users o ON o.id = t.owner_id
                LEFT JOIN accounts a ON a.id = d.account_id
                WHERE t.tenant_id = ? AND d.deleted_at IS NULL AND\s""" + where + " ORDER BY " + order + " LIMIT ?",
                (rs, i) -> {
                    SlaKind kind = SlaKind.valueOf(rs.getString("kind"));
                    Instant due = rs.getTimestamp("due_at").toInstant();
                    Timestamp warn = rs.getTimestamp("warn_at");
                    Timestamp ended = rs.getTimestamp("ended_at");
                    String outcome = rs.getString("outcome");
                    Status status = outcome != null ? Status.valueOf(outcome)
                            : !now.isBefore(due) ? Status.BREACHED
                            : warn != null && !now.isBefore(warn.toInstant()) ? Status.AT_RISK
                            : Status.ON_TRACK;
                    return new Timer(rs.getLong("id"), rs.getLong("deal_id"), rs.getString("title"), rs.getString("account"),
                            rs.getLong("owner_id"), rs.getString("owner"), kind,
                            kind.describe(rs.getInt("target_minutes"), rs.getString("stage")),
                            rs.getTimestamp("started_at").toInstant(), due, ended == null ? null : ended.toInstant(), status);
                },
                params.toArray());
    }

    // --- Report -----------------------------------------------------------------------------------

    public record PersonResult(long userId, String name, long met, long missed, long breachedNow, long running,
                               Integer metPercent, Long avgResponseMinutes) {}

    public record Report(int days, long met, long missed, long breachedNow, long running, Integer metPercent,
                         List<PersonResult> people) {}

    /**
     * Per person over the last {@code days}: timers finished in time vs late, plus what is late right
     * now. The average response time counts working minutes only, as the SLA does.
     */
    @GetMapping("/api/v1/sla/report")
    @Transactional(readOnly = true)
    public Report report(@AuthenticationPrincipal CurrentUser me, @RequestParam(defaultValue = "30") int days) {
        if (days < 1 || days > 366) {
            throw ApiException.badRequest("BAD_RANGE", "Choose between 1 and 366 days.");
        }
        AccessScope scope = scopes.of(me);
        int tenantId = TenantContext.require();
        WorkingHours hours = WorkingHours.of(jdbc, tenantId);
        Map<Long, long[]> counts = new LinkedHashMap<>();
        Map<Long, String> names = new LinkedHashMap<>();
        Map<Long, long[]> response = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.owner_id, o.name, t.outcome, t.ended_at, t.due_at, t.started_at, p.kind
                FROM sla_timers t JOIN users o ON o.id = t.owner_id JOIN sla_policies p ON p.id = t.policy_id
                WHERE t.tenant_id = ? AND (? OR t.owner_id = ANY (?))
                  AND (t.ended_at IS NULL OR (t.ended_at > ? AND t.outcome <> 'CANCELLED'))
                """,
                rs -> {
                    long owner = rs.getLong("owner_id");
                    names.put(owner, rs.getString("name"));
                    long[] c = counts.computeIfAbsent(owner, k -> new long[4]);
                    String outcome = rs.getString("outcome");
                    if ("MET".equals(outcome)) {
                        c[0]++;
                    } else if ("MISSED".equals(outcome)) {
                        c[1]++;
                    } else {
                        c[3]++;
                        if (!rs.getTimestamp("due_at").toInstant().isAfter(Instant.now())) {
                            c[2]++;
                        }
                    }
                    if (outcome != null && "RESPONSE".equals(rs.getString("kind"))) {
                        long[] r = response.computeIfAbsent(owner, k -> new long[2]);
                        r[0] += hours.workingMinutesBetween(rs.getTimestamp("started_at").toInstant(),
                                rs.getTimestamp("ended_at").toInstant());
                        r[1]++;
                    }
                },
                tenantId, scope.all(), scope.userIds().toArray(Long[]::new),
                Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS)));
        List<PersonResult> people = new ArrayList<>();
        long[] total = new long[4];
        counts.forEach((owner, c) -> {
            long[] r = response.get(owner);
            people.add(new PersonResult(owner, names.get(owner), c[0], c[1], c[2], c[3], percent(c[0], c[1]),
                    r == null ? null : r[0] / r[1]));
            for (int i = 0; i < 4; i++) {
                total[i] += c[i];
            }
        });
        people.sort((a, b) -> Long.compare(b.missed() + b.breachedNow(), a.missed() + a.breachedNow()));
        return new Report(days, total[0], total[1], total[2], total[3], percent(total[0], total[1]), people);
    }

    private static Integer percent(long met, long missed) {
        return met + missed == 0 ? null : (int) Math.round(100.0 * met / (met + missed));
    }
}
