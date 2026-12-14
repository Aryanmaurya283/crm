package com.crm.workflow;

import com.crm.live.email.EmailOutbox;
import com.crm.live.email.WorkingHours;
import com.crm.shared.events.EventLog.Recorded;
import com.crm.workflow.Workflow.Trigger;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs workflows. Three parts, all on the existing database (no queue servers, no third-party
 * automation service to pay for):
 *
 * <ol>
 *   <li><b>Matching</b> ({@link #on}): inside the transaction of the change, the company's active
 *       rules for that trigger are checked against the deal, and a run is queued for each match.
 *       Only matches are stored, so the run log is what rules actually did. A rule that matches
 *       more than {@code max-runs-per-hour} times in an hour (a big import) skips the rest and
 *       counts them, so a mistake cannot send thousands of emails.</li>
 *   <li><b>Idle deals</b> ({@link #scanIdle}): every 15 minutes, open deals untouched for a rule's
 *       number of days are matched, once per idle stretch, and only during working hours, so the
 *       nudges arrive when people are at work.</li>
 *   <li><b>Running</b> ({@link #runDue}): a worker claims queued runs ({@code SKIP LOCKED}, safe
 *       with several app instances) and carries out each in one transaction. A failed run is retried
 *       after 1 and 5 minutes; a rule whose runs fail {@value #PAUSE_AFTER} times in a row is paused
 *       and the admins are emailed, instead of failing silently for weeks.</li>
 * </ol>
 */
@Component
public class WorkflowEngine {

    static final int PAUSE_AFTER = 5;
    private static final int[] BACKOFF_MINUTES = {1, 5};
    private static final int BATCH = 20;
    private static final int IDLE_BATCH = 200;

    private static final Logger log = LoggerFactory.getLogger(WorkflowEngine.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final WorkflowStore store;
    private final WorkflowActions actions;
    private final EmailOutbox emails;
    private final int maxRunsPerHour;
    private final String publicUrl;
    private final Counter succeeded;
    private final Counter failed;

    public WorkflowEngine(JdbcTemplate jdbc, TransactionTemplate tx, WorkflowStore store, WorkflowActions actions,
                          EmailOutbox emails, MeterRegistry metrics,
                          @Value("${app.workflows.max-runs-per-hour:200}") int maxRunsPerHour,
                          @Value("${app.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.store = store;
        this.actions = actions;
        this.emails = emails;
        this.maxRunsPerHour = maxRunsPerHour;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
        this.succeeded = metrics.counter("pipewise.workflow.runs", "result", "succeeded");
        this.failed = metrics.counter("pipewise.workflow.runs", "result", "failed");
    }

    // --- 1. Matching events -----------------------------------------------------------------------

    @EventListener
    public void on(Recorded e) {
        Trigger trigger = switch (e.type()) {
            case DEAL_CREATED -> Trigger.DEAL_CREATED;
            case DEAL_STAGE_CHANGED -> Trigger.DEAL_STAGE_CHANGED;
            case DEAL_WON -> Trigger.DEAL_WON;
            case DEAL_LOST -> Trigger.DEAL_LOST;
            case SLA_BREACHED -> Trigger.SLA_BREACHED;
            default -> null;
        };
        if (trigger == null || e.entityId() == null) {
            return;
        }
        List<Workflow> rules = store.active(e.tenantId(), trigger);
        if (rules.isEmpty()) {
            return;
        }
        Integer from = null;
        if (trigger == Trigger.DEAL_STAGE_CHANGED && e.payload() != null && e.payload().get("from") instanceof Number n) {
            from = n.intValue();
        }
        Optional<DealContext> deal = DealContext.load(jdbc, e.entityId(), from, null);
        if (deal.isEmpty()) {
            return;
        }
        for (Workflow rule : rules) {
            if (deal.get().matches(rule.conditions())) {
                enqueue(rule, deal.get(), "event:" + e.id(), e.id());
            }
        }
    }

    private void enqueue(Workflow rule, DealContext deal, String dedupeKey, Long eventId) {
        Integer lastHour = jdbc.queryForObject("""
                SELECT count(*) FROM workflow_runs WHERE workflow_id = ? AND created_at > now() - INTERVAL '1 hour'
                """, Integer.class, rule.id());
        if (lastHour != null && lastHour >= maxRunsPerHour) {
            jdbc.update("UPDATE workflows SET throttled = throttled + 1 WHERE id = ?", rule.id());
            return;
        }
        jdbc.update("""
                INSERT INTO workflow_runs (workflow_id, tenant_id, deal_id, event_id, dedupe_key, context)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT (workflow_id, dedupe_key) DO NOTHING
                """, rule.id(), rule.tenantId(), deal.dealId(), eventId, dedupeKey, store.toJson(deal.asLog()));
    }

    // --- 2. Idle deals ----------------------------------------------------------------------------

    @Scheduled(fixedDelayString = "${app.workflows.idle-scan-interval:15m}", initialDelayString = "60s")
    public void scheduledIdleScan() {
        scanIdle();
    }

    /** Queues runs for deals that have gone quiet; returns how many. */
    public int scanIdle() {
        int queued = 0;
        for (int id : jdbc.queryForList("SELECT id FROM workflows WHERE active AND trigger = 'DEAL_IDLE'", Integer.class)) {
            Integer n = tx.execute(status -> scanIdle(store.get(id)));
            queued += n == null ? 0 : n;
        }
        return queued;
    }

    private int scanIdle(Workflow rule) {
        if (!rule.active() || !WorkingHours.of(jdbc, rule.tenantId()).isOpen(Instant.now())) {
            return 0;
        }
        // Last touch: a stage move or an activity logged by a person (rule-written notes do not count)
        List<Map<String, Object>> idle = jdbc.queryForList("""
                SELECT d.id, extract(epoch FROM t.last_touch)::bigint AS touched,
                       floor(extract(epoch FROM now() - t.last_touch) / 86400)::int AS days
                FROM deals d
                CROSS JOIN LATERAL (
                    SELECT greatest(d.stage_changed_at, (SELECT max(a.created_at) FROM activities a
                                                         WHERE a.deal_id = d.id AND a.deleted_at IS NULL AND a.workflow_id IS NULL))
                           AS last_touch) t
                WHERE d.tenant_id = ? AND d.deleted_at IS NULL AND d.closed_at IS NULL
                  AND t.last_touch < now() - make_interval(days => ?)
                  AND NOT EXISTS (SELECT 1 FROM workflow_runs r WHERE r.workflow_id = ?
                                  AND r.dedupe_key = 'idle:' || d.id || ':' || extract(epoch FROM t.last_touch)::bigint)
                ORDER BY t.last_touch LIMIT ?
                """, rule.tenantId(), rule.idleDays(), rule.id(), IDLE_BATCH);
        int queued = 0;
        for (Map<String, Object> row : idle) {
            long dealId = ((Number) row.get("id")).longValue();
            Optional<DealContext> deal = DealContext.load(jdbc, dealId, null, ((Number) row.get("days")).intValue());
            if (deal.isPresent() && deal.get().matches(rule.conditions())) {
                enqueue(rule, deal.get(), "idle:" + dealId + ":" + row.get("touched"), null);
                queued++;
            }
        }
        return queued;
    }

    // --- 3. Running -------------------------------------------------------------------------------

    private record Claimed(long id, int workflowId, long dealId, int attempts, Map<String, Object> context) {}

    @Scheduled(fixedDelayString = "${app.workflows.worker-interval:5s}", initialDelayString = "20s")
    public void scheduledRun() {
        runDue();
    }

    /** Carries out every queued run that is due; returns how many succeeded. */
    public int runDue() {
        int done = 0;
        List<Claimed> batch;
        do {
            batch = jdbc.query("""
                    UPDATE workflow_runs SET attempts = attempts + 1, next_attempt_at = now() + INTERVAL '2 minutes'
                    WHERE id IN (SELECT id FROM workflow_runs WHERE status = 'PENDING' AND next_attempt_at <= now()
                                 ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED)
                    RETURNING id, workflow_id, deal_id, attempts, context
                    """,
                    (rs, i) -> new Claimed(rs.getLong("id"), rs.getInt("workflow_id"), rs.getLong("deal_id"),
                            rs.getInt("attempts"), store.map(rs.getString("context"))),
                    BATCH);
            batch.sort((a, b) -> Long.compare(a.id(), b.id()));
            for (Claimed run : batch) {
                try {
                    tx.executeWithoutResult(status -> execute(run));
                    succeeded.increment();
                    done++;
                } catch (RuntimeException e) {
                    failed(run, e);
                }
            }
        } while (batch.size() == BATCH);
        return done;
    }

    private void execute(Claimed run) {
        Workflow rule = store.get(run.workflowId());
        List<String> lines;
        if (!rule.active()) {
            lines = List.of("Skipped: the rule was switched off before it ran");
        } else {
            Integer from = run.context().get("fromStageId") instanceof Number n ? n.intValue() : null;
            Integer idle = run.context().get("idleDays") instanceof Number n ? n.intValue() : null;
            Optional<DealContext> deal = DealContext.load(jdbc, run.dealId(), from, idle);
            lines = deal.isEmpty() ? List.of("Skipped: the deal was deleted") : actions.run(rule, deal.get(), run.id(), false);
        }
        jdbc.update("""
                UPDATE workflow_runs SET status = 'SUCCEEDED', finished_at = now(), result = CAST(? AS jsonb), error = NULL
                WHERE id = ?
                """, store.toJson(lines), run.id());
        jdbc.update("UPDATE workflows SET last_run_at = now(), consecutive_failures = 0 WHERE id = ?", run.workflowId());
    }

    private void failed(Claimed run, RuntimeException e) {
        failed.increment();
        String error = EmailOutbox.oneLine(e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()), 500);
        if (run.attempts() <= BACKOFF_MINUTES.length) {
            log.warn("Workflow run {} failed (attempt {}), retrying: {}", run.id(), run.attempts(), error);
            jdbc.update("UPDATE workflow_runs SET next_attempt_at = now() + make_interval(mins => ?), error = ? WHERE id = ?",
                    BACKOFF_MINUTES[run.attempts() - 1], error, run.id());
            return;
        }
        log.error("Workflow run {} failed after {} attempts: {}", run.id(), run.attempts(), error, e);
        tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE workflow_runs SET status = 'FAILED', finished_at = now(), error = ? WHERE id = ?", error, run.id());
            Integer failures = jdbc.queryForObject("""
                    UPDATE workflows SET consecutive_failures = consecutive_failures + 1, last_run_at = now() WHERE id = ?
                    RETURNING consecutive_failures
                    """, Integer.class, run.workflowId());
            if (failures != null && failures >= PAUSE_AFTER) {
                pause(run.workflowId(), failures, error);
            }
        });
    }

    /** Reads only the name and company: the rule itself may be what cannot be read. */
    private void pause(int workflowId, int failures, String error) {
        String reason = EmailOutbox.oneLine("Paused automatically after " + failures + " runs in a row failed. Last error: " + error, 300);
        if (jdbc.update("UPDATE workflows SET active = FALSE, paused_reason = ? WHERE id = ? AND active", reason, workflowId) == 0) {
            return;
        }
        record Rule(int id, int tenantId, String name) {}
        Rule rule = jdbc.queryForObject("SELECT id, tenant_id, name FROM workflows WHERE id = ?",
                (rs, i) -> new Rule(rs.getInt("id"), rs.getInt("tenant_id"), rs.getString("name")), workflowId);
        jdbc.query("SELECT id, email, name FROM users WHERE tenant_id = ? AND role = 'ADMIN' AND active", rs -> {
            String body = String.join("\n", "Hi " + rs.getString("name").split(" ")[0] + ",", "",
                    "The workflow \"" + rule.name() + "\" has been paused because it kept failing:", "", reason, "",
                    "Check the rule (for example a person or webhook it uses may have been removed), then switch it back on:",
                    "", "  " + publicUrl + "/workflows", "", "You get this email because you are an admin in Pipewise.");
            emails.enqueue(rule.tenantId(), rs.getLong("id"), rs.getString("email"), "Workflow paused: " + rule.name(), body,
                    "wf-paused:" + rule.id() + ":" + System.currentTimeMillis() / 60_000);
        }, rule.tenantId());
    }

    /** Run history is kept 90 days. */
    @Scheduled(cron = "${app.events.maintenance-cron:0 15 3 * * *}", zone = "UTC")
    public void purgeOld() {
        jdbc.update("DELETE FROM workflow_runs WHERE status <> 'PENDING' AND created_at < now() - INTERVAL '90 days'");
    }
}
