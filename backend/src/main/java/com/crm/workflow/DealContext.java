package com.crm.workflow;

import com.crm.shared.Money;
import com.crm.workflow.Workflow.Condition;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The facts about a deal that conditions test and placeholders show, plus what the event itself
 * adds (the stage it came from, how many days it was idle).
 */
public record DealContext(long dealId, String title, long amountMinor, String currency, int stageId, String stage,
                          Integer fromStageId, String fromStage, Integer sourceId, String source, long ownerId, String owner,
                          Long teamId, Long managerId, Integer lostReasonId, String account, String contact,
                          Integer idleDays, boolean open) {

    /** Loads the deal as it is now; empty if it does not exist or is deleted. */
    static Optional<DealContext> load(JdbcTemplate jdbc, long dealId, Integer fromStageId, Integer idleDays) {
        return jdbc.query("""
                SELECT d.id, d.title, d.amount_minor, d.currency, d.stage_id, s.name AS stage, d.source_id, ls.name AS source,
                       d.owner_id, o.name AS owner, o.team_id, tm.manager_id, d.lost_reason_id, a.name AS account,
                       trim(c.first_name || ' ' || coalesce(c.last_name, '')) AS contact, d.closed_at,
                       fs.name AS from_stage
                FROM deals d
                JOIN pipeline_stages s ON s.id = d.stage_id
                JOIN users o ON o.id = d.owner_id
                LEFT JOIN teams tm ON tm.id = o.team_id
                LEFT JOIN lead_sources ls ON ls.id = d.source_id
                LEFT JOIN accounts a ON a.id = d.account_id
                LEFT JOIN contacts c ON c.id = d.contact_id
                LEFT JOIN pipeline_stages fs ON fs.id = ?
                WHERE d.id = ? AND d.deleted_at IS NULL
                """,
                (rs, i) -> new DealContext(rs.getLong("id"), rs.getString("title"), rs.getLong("amount_minor"),
                        rs.getString("currency").trim(), rs.getInt("stage_id"), rs.getString("stage"), fromStageId,
                        rs.getString("from_stage"), (Integer) rs.getObject("source_id"), rs.getString("source"),
                        rs.getLong("owner_id"), rs.getString("owner"), (Long) rs.getObject("team_id"),
                        (Long) rs.getObject("manager_id"), (Integer) rs.getObject("lost_reason_id"), rs.getString("account"),
                        rs.getString("contact"), idleDays, rs.getTimestamp("closed_at") == null),
                fromStageId, dealId).stream().findFirst();
    }

    DealContext withOwner(long id, String name, Long team, Long manager) {
        return new DealContext(dealId, title, amountMinor, currency, stageId, stage, fromStageId, fromStage, sourceId, source,
                id, name, team, manager, lostReasonId, account, contact, idleDays, open);
    }

    boolean matches(List<Condition> conditions) {
        return conditions.stream().allMatch(this::matches);
    }

    boolean matches(Condition c) {
        return switch (c.op()) {
            case AT_LEAST -> amountMinor >= c.amountMinor();
            case AT_MOST -> amountMinor <= c.amountMinor();
            case IS_ANY_OF -> value(c) != null && c.ids().contains(value(c));
            case IS_NONE_OF -> value(c) == null || !c.ids().contains(value(c));
        };
    }

    private Long value(Condition c) {
        Number n = switch (c.field()) {
            case STAGE -> stageId;
            case FROM_STAGE -> fromStageId;
            case SOURCE -> sourceId;
            case OWNER -> ownerId;
            case TEAM -> teamId;
            case LOST_REASON -> lostReasonId;
            case AMOUNT -> amountMinor;
        };
        return n == null ? null : n.longValue();
    }

    /** Values for {{placeholders}}. */
    Map<String, String> placeholders(String workflow, Locale locale, String publicUrl) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("deal", title);
        v.put("amount", Money.format(amountMinor, currency, locale));
        v.put("stage", stage);
        v.put("previousStage", fromStage == null ? "" : fromStage);
        v.put("owner", owner);
        v.put("account", account == null ? "" : account);
        v.put("contact", contact == null ? "" : contact);
        v.put("source", source == null ? "" : source);
        v.put("link", publicUrl + "/deals/" + dealId);
        v.put("idleDays", idleDays == null ? "" : String.valueOf(idleDays));
        v.put("workflow", workflow);
        return v;
    }

    /** Stored with each run, so the log shows what the deal looked like when the rule matched. */
    Map<String, Object> asLog() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deal", title);
        m.put("amountMinor", amountMinor);
        m.put("stage", stage);
        if (fromStage != null) {
            m.put("fromStageId", fromStageId);
            m.put("previousStage", fromStage);
        }
        m.put("owner", owner);
        if (idleDays != null) {
            m.put("idleDays", idleDays);
        }
        return m;
    }
}
