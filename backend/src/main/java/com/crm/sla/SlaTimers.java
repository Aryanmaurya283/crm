package com.crm.sla;

import com.crm.live.email.WorkingHours;
import com.crm.shared.events.EventLog.Recorded;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Starts and stops SLA clocks as deals change. It listens to the events the app records anyway and
 * runs inside the same transaction, so a timer exists if and only if the change that started it
 * committed, and no code path that moves a deal can forget to start one.
 *
 * <ul>
 *   <li>A deal created in, or moved into, a stage gets one timer per active policy of that stage.</li>
 *   <li>Moving it on ends its timers: met if before the deadline, missed if after.</li>
 *   <li>A call, meeting, email or note logged on the deal ends its RESPONSE timers the same way.</li>
 *   <li>Deleting the deal cancels its timers; restoring it starts fresh ones.</li>
 *   <li>Reassigning the deal hands its running timers to the new owner.</li>
 * </ul>
 */
@Component
public class SlaTimers {

    private final JdbcTemplate jdbc;

    public SlaTimers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener
    public void on(Recorded e) {
        if (e.entityId() == null) {
            return;
        }
        switch (e.type()) {
            case DEAL_CREATED, DEAL_RESTORED -> startForCurrentStage(e.tenantId(), e.entityId(), e.createdAt());
            case DEAL_STAGE_CHANGED -> {
                end(e.entityId(), null);
                startForCurrentStage(e.tenantId(), e.entityId(), e.createdAt());
            }
            case DEAL_DELETED -> jdbc.update("""
                    UPDATE sla_timers SET ended_at = now(), outcome = 'CANCELLED' WHERE deal_id = ? AND ended_at IS NULL
                    """, e.entityId());
            case DEAL_REASSIGNED -> jdbc.update("""
                    UPDATE sla_timers SET owner_id = d.owner_id FROM deals d
                    WHERE d.id = sla_timers.deal_id AND sla_timers.deal_id = ? AND sla_timers.ended_at IS NULL
                    """, e.entityId());
            case ACTIVITY_LOGGED -> {
                Object deal = e.payload() == null ? null : e.payload().get("dealId");
                // A note written by a workflow is not someone responding to the customer
                boolean automated = e.payload() != null && e.payload().containsKey("workflowId");
                if (deal instanceof Number id && !automated) {
                    end(id.longValue(), SlaKind.RESPONSE);
                }
            }
            default -> { }
        }
    }

    /** Ends a deal's running timers (all, or only one kind); returns how many. */
    int end(long dealId, SlaKind kind) {
        return jdbc.update("""
                UPDATE sla_timers t SET ended_at = now(), outcome = CAST(CASE WHEN now() <= t.due_at THEN 'MET' ELSE 'MISSED' END AS sla_outcome)
                FROM sla_policies p
                WHERE p.id = t.policy_id AND t.deal_id = ? AND t.ended_at IS NULL AND (CAST(? AS sla_kind) IS NULL OR p.kind = CAST(? AS sla_kind))
                """, dealId, kind == null ? null : kind.name(), kind == null ? null : kind.name());
    }

    private record Policy(int id, int targetMinutes, int warnPercent) {}

    private void startForCurrentStage(int tenantId, long dealId, Instant at) {
        List<Policy> policies = jdbc.query("""
                SELECT p.id, p.target_minutes, p.warn_percent
                FROM deals d JOIN sla_policies p ON p.stage_id = d.stage_id AND p.active
                WHERE d.id = ? AND d.deleted_at IS NULL AND d.closed_at IS NULL
                """, (rs, i) -> new Policy(rs.getInt("id"), rs.getInt("target_minutes"), rs.getInt("warn_percent")), dealId);
        if (policies.isEmpty()) {
            return;
        }
        WorkingHours hours = WorkingHours.of(jdbc, tenantId);
        for (Policy policy : policies) {
            start(tenantId, dealId, policy.id(), policy.targetMinutes(), policy.warnPercent(), hours, at);
        }
    }

    /** Starts one timer for a deal now; does nothing if one is already running for that policy. */
    void start(int tenantId, long dealId, int policyId, int targetMinutes, int warnPercent, WorkingHours hours, Instant at) {
        Instant due = hours.plusWorkingMinutes(at, targetMinutes);
        Instant warn = warnPercent == 0 ? null : hours.plusWorkingMinutes(at, (long) targetMinutes * warnPercent / 100);
        jdbc.update("""
                INSERT INTO sla_timers (tenant_id, deal_id, policy_id, owner_id, started_at, warn_at, due_at)
                SELECT ?, d.id, ?, d.owner_id, ?, ?, ? FROM deals d WHERE d.id = ?
                ON CONFLICT (deal_id, policy_id) WHERE ended_at IS NULL DO NOTHING
                """, tenantId, policyId, Timestamp.from(at), warn == null ? null : Timestamp.from(warn), Timestamp.from(due), dealId);
    }
}
