package com.crm.sla;

import com.crm.live.email.EmailOutbox;
import com.crm.live.email.WorkingHours;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every minute: warns owners whose SLA deadline is close, and records and announces breaches.
 *
 * <ul>
 *   <li><b>Warning</b> (at the policy's warn percentage, e.g. 80% of the time): an email to the owner.</li>
 *   <li><b>Breach:</b> an {@code SLA_BREACHED} event (live feed, audit trail, webhooks) and an email
 *       to the owner and their team manager, or the admins when the owner has no team manager.</li>
 *   <li>Each step is stamped ({@code warned_at}, {@code breached_at}) in the transaction that queues
 *       its email, so it happens exactly once; rows are claimed with {@code SKIP LOCKED}, so several
 *       app instances can run this safely.</li>
 *   <li>Emails wait for working hours, like every other notification; one email per person per run.</li>
 * </ul>
 */
@Component
public class SlaMonitor {

    private static final int BATCH = 200;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmailOutbox outbox;
    private final EventLog events;
    private final String publicUrl;

    public SlaMonitor(JdbcTemplate jdbc, TransactionTemplate tx, EmailOutbox outbox, EventLog events,
                      @Value("${app.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.outbox = outbox;
        this.events = events;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    private record Step(long timerId, long dealId, String deal, String account, long ownerId, String owner, String ownerEmail,
                        Long managerId, SlaKind kind, int targetMinutes, String stage, int policyId, Instant dueAt) {
        String label() {
            return kind.describe(targetMinutes, stage);
        }
    }

    private record Recipient(long id, String email, String name) {}

    private record Line(Step step, boolean breach) {}

    @Scheduled(fixedDelayString = "${app.sla.check-interval:60s}", initialDelayString = "30s")
    public void scheduled() {
        run();
    }

    /** Sends due warnings and handles due breaches; returns how many breaches were recorded. */
    public int run() {
        int breaches = 0;
        List<Integer> tenants = jdbc.queryForList("""
                SELECT DISTINCT t.tenant_id FROM sla_timers t
                WHERE t.ended_at IS NULL AND ((t.breached_at IS NULL AND t.due_at <= now())
                                           OR (t.warned_at IS NULL AND t.breached_at IS NULL AND t.warn_at <= now()))
                """, Integer.class);
        for (int tenantId : tenants) {
            Boolean active = jdbc.queryForObject("SELECT active FROM tenants WHERE id = ?", Boolean.class, tenantId);
            if (!Boolean.TRUE.equals(active) || !WorkingHours.of(jdbc, tenantId).isOpen(Instant.now())) {
                continue;
            }
            Result result;
            do {
                result = tx.execute(status -> batch(tenantId));
                breaches += result == null ? 0 : result.breaches();
            } while (result != null && result.more());
        }
        return breaches;
    }

    private record Result(int breaches, boolean more) {}

    /** One batch of breaches, then warnings. */
    private Result batch(int tenantId) {
        List<Step> breached = claim(tenantId, """
                UPDATE sla_timers SET breached_at = now()
                WHERE id IN (SELECT id FROM sla_timers WHERE tenant_id = ? AND ended_at IS NULL AND breached_at IS NULL
                             AND due_at <= now() ORDER BY due_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING id
                """);
        // A timer past its deadline gets the breach email only, never a late warning as well
        List<Step> warned = claim(tenantId, """
                UPDATE sla_timers SET warned_at = now()
                WHERE id IN (SELECT id FROM sla_timers WHERE tenant_id = ? AND ended_at IS NULL AND breached_at IS NULL
                             AND warned_at IS NULL AND warn_at <= now() ORDER BY warn_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING id
                """);
        if (breached.isEmpty() && warned.isEmpty()) {
            return new Result(0, false);
        }
        Company company = company(tenantId);
        Map<Recipient, List<Line>> mail = new LinkedHashMap<>();
        List<Recipient> admins = null;
        for (Step step : breached) {
            events.recordFor(tenantId, EventType.SLA_BREACHED, EntityType.DEAL, step.dealId(), null, Map.of(
                    "assigneeId", step.ownerId(), "policyId", step.policyId(), "kind", step.kind().name(),
                    "targetMinutes", step.targetMinutes(), "label", step.label(), "dueAt", step.dueAt().toString()));
            add(mail, new Recipient(step.ownerId(), step.ownerEmail(), step.owner()), new Line(step, true));
            List<Recipient> bosses;
            if (step.managerId() != null && step.managerId() != step.ownerId()) {
                bosses = jdbc.query("SELECT id, email, name FROM users WHERE id = ? AND active",
                        (rs, i) -> new Recipient(rs.getLong("id"), rs.getString("email"), rs.getString("name")), step.managerId());
            } else {
                if (admins == null) {
                    admins = jdbc.query("SELECT id, email, name FROM users WHERE tenant_id = ? AND role = 'ADMIN' AND active",
                            (rs, i) -> new Recipient(rs.getLong("id"), rs.getString("email"), rs.getString("name")), tenantId);
                }
                bosses = admins;
            }
            bosses.stream().filter(b -> b.id() != step.ownerId()).forEach(b -> add(mail, b, new Line(step, true)));
        }
        for (Step step : warned) {
            add(mail, new Recipient(step.ownerId(), step.ownerEmail(), step.owner()), new Line(step, false));
        }
        mail.forEach((to, lines) -> outbox.enqueue(tenantId, to.id(), to.email(), subject(to, lines),
                body(company, to, lines), "sla:" + to.id() + ":" + lines.stream()
                        .map(l -> (l.breach() ? "b" : "w") + l.step().timerId()).reduce((a, b) -> a + "," + b).orElse("")));
        return new Result(breached.size(), breached.size() == BATCH || warned.size() == BATCH);
    }

    private List<Step> claim(int tenantId, String update) {
        List<Long> ids = jdbc.queryForList(update, Long.class, tenantId, BATCH);
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT t.id, t.deal_id, d.title, a.name AS account, t.owner_id, o.name AS owner, o.email AS owner_email,
                       o.active AS owner_active, tm.manager_id, p.kind, p.target_minutes, p.id AS policy_id, s.name AS stage, t.due_at
                FROM sla_timers t
                JOIN sla_policies p ON p.id = t.policy_id
                JOIN pipeline_stages s ON s.id = p.stage_id
                JOIN deals d ON d.id = t.deal_id
                JOIN users o ON o.id = t.owner_id
                LEFT JOIN teams tm ON tm.id = o.team_id
                LEFT JOIN accounts a ON a.id = d.account_id
                WHERE t.id = ANY (?)
                ORDER BY t.due_at
                """,
                (rs, i) -> new Step(rs.getLong("id"), rs.getLong("deal_id"), rs.getString("title"), rs.getString("account"),
                        rs.getLong("owner_id"), rs.getString("owner"), rs.getBoolean("owner_active") ? rs.getString("owner_email") : null,
                        (Long) rs.getObject("manager_id"), SlaKind.valueOf(rs.getString("kind")), rs.getInt("target_minutes"),
                        rs.getString("stage"), rs.getInt("policy_id"), rs.getTimestamp("due_at").toInstant()),
                (Object) ids.toArray(Long[]::new));
    }

    private static void add(Map<Recipient, List<Line>> mail, Recipient to, Line line) {
        if (to.email() != null) {
            mail.computeIfAbsent(to, k -> new ArrayList<>()).add(line);
        }
    }

    private static String subject(Recipient to, List<Line> lines) {
        if (lines.size() == 1) {
            Line line = lines.get(0);
            String deal = line.step().deal();
            if (!line.breach()) {
                return "SLA at risk: " + deal;
            }
            return line.step().ownerId() == to.id() ? "SLA missed: " + deal : "SLA missed in your team: " + deal + " (" + line.step().owner() + ")";
        }
        long missed = lines.stream().filter(Line::breach).count();
        return missed == 0 ? lines.size() + " deals close to their SLA deadline"
                : missed + (missed == 1 ? " SLA missed" : " SLAs missed") + (missed < lines.size() ? ", " + (lines.size() - missed) + " at risk" : "");
    }

    private String body(Company company, Recipient to, List<Line> lines) {
        List<String> out = new ArrayList<>(List.of("Hi " + to.name().split(" ")[0] + ",", ""));
        List<Line> missed = lines.stream().filter(Line::breach).toList();
        List<Line> risk = lines.stream().filter(l -> !l.breach()).toList();
        if (!missed.isEmpty()) {
            out.add(missed.size() == 1 ? "This deal missed its SLA:" : "These deals missed their SLA:");
            missed.forEach(l -> describe(out, company, to, l));
        }
        if (!risk.isEmpty()) {
            if (!missed.isEmpty()) {
                out.add("");
            }
            out.add(risk.size() == 1 ? "This deal is close to its SLA deadline:" : "These deals are close to their SLA deadline:");
            risk.forEach(l -> describe(out, company, to, l));
        }
        out.addAll(List.of("", "Logging a call, meeting, email or note on the deal meets a response SLA;",
                "moving the deal to its next stage meets both kinds.", "Times are in " + company.zone().getId() + ".", "",
                "You get this email from Pipewise (" + company.name() + ")."));
        return String.join("\n", out);
    }

    private void describe(List<String> out, Company company, Recipient to, Line line) {
        Step s = line.step();
        out.add("");
        out.add("  " + EmailOutbox.oneLine(s.deal(), 200) + (s.account() != null ? " (" + s.account() + ")" : ""));
        out.add("    Rule: " + s.label());
        out.add("    Deadline: " + s.dueAt().atZone(company.zone()).format(WHEN.withLocale(company.locale()))
                + (line.breach() ? "" : " (in " + Duration.between(Instant.now(), s.dueAt()).toMinutes() + " minutes)"));
        if (s.ownerId() != to.id()) {
            out.add("    Owner: " + s.owner());
        }
        out.add("    Open it: " + publicUrl + "/deals/" + s.dealId());
    }

    private record Company(String name, ZoneId zone, Locale locale) {}

    private Company company(int tenantId) {
        return jdbc.queryForObject("SELECT name, timezone, locale FROM tenants WHERE id = ?",
                (rs, i) -> new Company(rs.getString("name"), ZoneId.of(rs.getString("timezone")),
                        Locale.forLanguageTag(rs.getString("locale"))), tenantId);
    }
}
