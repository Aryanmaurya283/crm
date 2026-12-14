package com.crm.live.email;

import com.crm.shared.Money;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tells admins, and the owner's team manager, about every new lead (a newly created deal).
 *
 * <ul>
 *   <li><b>Nothing missed:</b> every new deal row starts with {@code lead_alert_pending = true}
 *       (a column default, so no code path can forget it). This job clears the flag in the same
 *       transaction that queues the emails.</li>
 *   <li><b>No floods:</b> everything pending for a company is sent as one email per person, so 40
 *       leads added in a burst are one "40 new leads" email, not 40.</li>
 *   <li><b>Working hours:</b> leads added at night are announced when the working day starts.</li>
 *   <li>Nobody is told about a lead they added themselves; anyone can switch these emails off in
 *       their email preferences, and an admin can switch them off for the company.</li>
 * </ul>
 */
@Component
public class NewLeadAlerts {

    private static final int BATCH = 500;
    private static final int MAX_LISTED = 30;
    /** A lead still unannounced after this long (the job was down) is dropped rather than sent stale. */
    private static final Duration MAX_AGE = Duration.ofDays(7);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmailOutbox outbox;
    private final String publicUrl;

    public NewLeadAlerts(JdbcTemplate jdbc, TransactionTemplate tx, EmailOutbox outbox,
                         @Value("${app.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.outbox = outbox;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    private record Company(int id, String name, ZoneId zone, Locale locale, boolean active, boolean alerts,
                           WorkingHours hours) {}

    private record Lead(long id, String title, long amountMinor, String currency, String stage, String account,
                        String contact, String source, long ownerId, String owner, long createdBy, String creator,
                        Long teamManagerId, Instant createdAt) {}

    private record Recipient(long id, String email, String name) {
        String firstName() {
            return name.split(" ")[0];
        }
    }

    @Scheduled(fixedDelayString = "${app.notifications.lead-alert-interval:60s}", initialDelayString = "25s")
    public void scheduled() {
        run();
    }

    /** Announces every pending new lead in companies within working hours; returns how many leads were handled. */
    public int run() {
        int total = 0;
        for (int tenantId : jdbc.queryForList("SELECT DISTINCT tenant_id FROM deals WHERE lead_alert_pending", Integer.class)) {
            Company company = company(tenantId);
            if (!company.active() || !company.alerts()) {
                // Switched off: forget them, so switching on later does not announce old leads
                jdbc.update("UPDATE deals SET lead_alert_pending = FALSE WHERE tenant_id = ? AND lead_alert_pending", tenantId);
                continue;
            }
            if (!company.hours().isOpen(Instant.now())) {
                continue;
            }
            int n;
            do {
                Integer done = tx.execute(status -> announce(company));
                n = done == null ? 0 : done;
                total += n;
            } while (n == BATCH);
        }
        return total;
    }

    private int announce(Company company) {
        List<Long> claimed = jdbc.queryForList("""
                WITH due AS (SELECT id FROM deals WHERE tenant_id = ? AND lead_alert_pending
                             ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED)
                UPDATE deals d SET lead_alert_pending = FALSE FROM due WHERE d.id = due.id RETURNING d.id
                """, Long.class, company.id(), BATCH);
        if (claimed.isEmpty()) {
            return 0;
        }
        List<Lead> leads = leads(claimed);
        List<Recipient> admins = jdbc.query("""
                SELECT id, email, name FROM users
                WHERE tenant_id = ? AND role = 'ADMIN' AND active AND email_new_leads
                """, (rs, i) -> new Recipient(rs.getLong("id"), rs.getString("email"), rs.getString("name")), company.id());
        Map<Long, Recipient> managers = new LinkedHashMap<>();
        List<Long> managerIds = leads.stream().map(Lead::teamManagerId).filter(id -> id != null).distinct().toList();
        if (!managerIds.isEmpty()) {
            jdbc.query("SELECT id, email, name FROM users WHERE active AND email_new_leads AND id = ANY (?)",
                    rs -> {
                        managers.put(rs.getLong("id"), new Recipient(rs.getLong("id"), rs.getString("email"), rs.getString("name")));
                    },
                    (Object) managerIds.toArray(Long[]::new));
        }

        // Who hears about what: admins about every lead, a manager about their team's
        Map<Recipient, List<Lead>> byRecipient = new LinkedHashMap<>();
        for (Lead lead : leads) {
            List<Recipient> told = new ArrayList<>(admins);
            Recipient manager = lead.teamManagerId() == null ? null : managers.get(lead.teamManagerId());
            if (manager != null && told.stream().noneMatch(r -> r.id() == manager.id())) {
                told.add(manager);
            }
            told.stream().filter(r -> r.id() != lead.createdBy())
                    .forEach(r -> byRecipient.computeIfAbsent(r, k -> new ArrayList<>()).add(lead));
        }
        byRecipient.forEach((to, list) -> outbox.enqueue(company.id(), to.id(), to.email(), subject(list),
                body(company, to, list), dedupeKey(to, list)));
        return claimed.size();
    }

    private List<Lead> leads(List<Long> ids) {
        return jdbc.query("""
                SELECT d.id, d.title, d.amount_minor, d.currency, d.created_at, d.owner_id, d.created_by,
                       s.name AS stage, a.name AS account,
                       trim(c.first_name || ' ' || coalesce(c.last_name, '')) AS contact,
                       ls.name AS source, o.name AS owner, cb.name AS creator, tm.manager_id
                FROM deals d
                JOIN pipeline_stages s ON s.id = d.stage_id
                JOIN users o ON o.id = d.owner_id
                JOIN users cb ON cb.id = d.created_by
                LEFT JOIN teams tm ON tm.id = o.team_id
                LEFT JOIN accounts a ON a.id = d.account_id
                LEFT JOIN contacts c ON c.id = d.contact_id
                LEFT JOIN lead_sources ls ON ls.id = d.source_id
                WHERE d.id = ANY (?) AND d.deleted_at IS NULL AND d.created_at > ?
                ORDER BY d.created_at, d.id
                """,
                (rs, i) -> new Lead(rs.getLong("id"), rs.getString("title"), rs.getLong("amount_minor"),
                        rs.getString("currency"), rs.getString("stage"), rs.getString("account"), rs.getString("contact"),
                        rs.getString("source"), rs.getLong("owner_id"), rs.getString("owner"), rs.getLong("created_by"),
                        rs.getString("creator"), (Long) rs.getObject("manager_id"), rs.getTimestamp("created_at").toInstant()),
                ids.toArray(Long[]::new), java.sql.Timestamp.from(Instant.now().minus(MAX_AGE)));
    }

    private static String subject(List<Lead> leads) {
        if (leads.size() == 1) {
            Lead lead = leads.get(0);
            return "New lead: " + lead.title() + (lead.account() != null ? " (" + lead.account() + ")" : "");
        }
        return leads.size() + " new leads";
    }

    private String body(Company company, Recipient to, List<Lead> leads) {
        List<String> lines = new ArrayList<>(List.of("Hi " + to.firstName() + ",", ""));
        lines.add(leads.size() == 1 ? "A new lead was added:" : leads.size() + " new leads were added:");
        Map<String, Long> byOwner = leads.stream().collect(Collectors.groupingBy(Lead::owner, LinkedHashMap::new, Collectors.counting()));
        if (leads.size() > 1) {
            lines.add("(" + byOwner.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining(", ")) + ")");
        }
        int listed = 0;
        for (Lead lead : leads) {
            if (listed++ >= MAX_LISTED) {
                lines.add("");
                lines.add("...and " + (leads.size() - MAX_LISTED) + " more: " + publicUrl + "/pipeline");
                break;
            }
            lines.add("");
            lines.add("  " + EmailOutbox.oneLine(lead.title(), 200));
            String party = lead.account() != null
                    ? lead.account() + (lead.contact() != null ? ", " + lead.contact() : "")
                    : lead.contact();
            if (party != null) {
                lines.add("    For: " + party);
            }
            if (lead.amountMinor() > 0) {
                lines.add("    Value: " + Money.format(lead.amountMinor(), lead.currency(), company.locale()));
            }
            lines.add("    Stage: " + lead.stage() + (lead.source() != null ? " | Source: " + lead.source() : ""));
            lines.add("    Owner: " + lead.owner() + (lead.createdBy() != lead.ownerId() ? " (added by " + lead.creator() + ")" : ""));
            lines.add("    Added: " + lead.createdAt().atZone(company.zone()).format(WHEN.withLocale(company.locale())));
            lines.add("    Open it: " + publicUrl + "/deals/" + lead.id());
        }
        lines.addAll(List.of("", "Times are in " + company.zone().getId() + ".", "",
                "You get this email from Pipewise (" + company.name() + "). To stop new-lead emails,",
                "open Pipewise and click \"Email preferences\" under your name."));
        return String.join("\n", lines);
    }

    private static String dedupeKey(Recipient to, List<Lead> leads) {
        String key = to.id() + "|" + leads.stream().map(l -> String.valueOf(l.id())).collect(Collectors.joining(","));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "leads:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Company company(int tenantId) {
        return jdbc.queryForObject("""
                SELECT name, timezone, locale, active, new_lead_alerts, workday_start_minute, workday_end_minute, work_days
                FROM tenants WHERE id = ?
                """,
                (rs, i) -> {
                    ZoneId zone = ZoneId.of(rs.getString("timezone"));
                    return new Company(tenantId, rs.getString("name"), zone, Locale.forLanguageTag(rs.getString("locale")),
                            rs.getBoolean("active"), rs.getBoolean("new_lead_alerts"),
                            new WorkingHours(zone, rs.getInt("workday_start_minute"), rs.getInt("workday_end_minute"),
                                    rs.getInt("work_days")));
                },
                tenantId);
    }
}
