package com.crm.live.email;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the emails that follow-ups are waiting for ({@code tasks.next_email_at} has passed). The rules:
 *
 * <ul>
 *   <li><b>What:</b> a "due soon" notice before the deadline; the overdue alert a few minutes after it
 *       ({@code overdue-grace}, planned by {@link OverdueFollowUps}); then a reminder every
 *       {@code reminder-interval} while it stays undone, at most {@code max-reminders} times; and finally
 *       one email to the assignee's team manager, or to the admins when they have no manager
 *       ({@code escalate-to-manager}), {@code escalate-after} after the overdue alert went out.</li>
 *   <li><b>When:</b> only within the company's working hours. Outside them nothing is sent; the emails
 *       wait, and the first run of the next working morning sends them.</li>
 *   <li><b>How many:</b> one email per person, listing everything due for them, so ten overdue
 *       follow-ups make one email, not ten. When an email goes to someone anyway, it also brings forward
 *       the reminders of their other overdue follow-ups instead of sending each on its own later, lists
 *       their overdue ones already waiting for the manager, and takes along anything else due for them
 *       within the next {@link #window}.</li>
 *   <li><b>Who:</b> people can turn off "due soon" notices and reminders for themselves; the overdue
 *       alert and the escalation always go. Deactivated people get nothing.</li>
 * </ul>
 *
 * Each batch runs in one transaction that claims the follow-ups ({@code FOR UPDATE SKIP LOCKED}),
 * queues the emails in the outbox and plans the next email, so it is safe with several app instances
 * and a crash can neither lose nor repeat an email.
 */
@Component
public class FollowUpEmails {

    private static final int BATCH = 500;
    /** Longest list in one email; the rest is one link away. */
    private static final int MAX_LISTED = 30;
    private static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a");

    /** STILL_OPEN: overdue, reminders used up, waiting for the manager; listed for its assignee, changes nothing. */
    enum Kind { DUE_SOON, ALERT, REMINDER, ESCALATION, STILL_OPEN }

    private record Company(int id, String name, ZoneId zone, Locale locale, boolean active, WorkingHours hours) {}

    private record Person(long id, String email, String name, boolean active, boolean admin, boolean dueSoon,
                          boolean reminders, Long managerId) {
        String firstName() { return name.split(" ")[0]; }
    }

    private record FollowUp(long id, long assigneeId, String title, Instant dueAt, int emailsSent, Instant nextEmailAt,
                            Instant alertedAt, String about) {}

    /**
     * One line of an email to {@code to}: a follow-up and why it is mentioned. {@code escalateAt} is when
     * {@code tellWho} ("your manager", "the admins") hears of it if it stays undone, for lines that say so.
     */
    private record Item(Kind kind, FollowUp task, Person assignee, Person to, boolean lastReminder, Instant escalateAt,
                        String tellWho) {
        /** An escalation sent to the admins because the assignee has no manager. */
        boolean toAdmins() { return kind == Kind.ESCALATION && !Long.valueOf(to.id()).equals(assignee.managerId()); }
    }

    private record Batch(int found, int handled) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmailOutbox outbox;
    private final Duration interval;
    /** How early an email may go to travel with another one for the same person: a quarter hour, at most half the interval. */
    private final Duration window;
    private final int maxReminders;
    private final boolean escalate;
    private final Duration escalateAfter;
    private final String publicUrl;

    public FollowUpEmails(JdbcTemplate jdbc, TransactionTemplate tx, EmailOutbox outbox,
                          @Value("${app.notifications.reminder-interval:1h}") Duration interval,
                          @Value("${app.notifications.max-reminders:1}") int maxReminders,
                          @Value("${app.notifications.escalate-to-manager:true}") boolean escalate,
                          @Value("${app.notifications.escalate-after:2h}") Duration escalateAfter,
                          @Value("${app.public-url}") String publicUrl) {
        if (interval.isNegative() || interval.isZero() || maxReminders < 0 || escalateAfter.isNegative()) {
            throw new IllegalStateException(
                    "app.notifications: reminder-interval must be positive; max-reminders and escalate-after cannot be negative");
        }
        this.jdbc = jdbc;
        this.tx = tx;
        this.outbox = outbox;
        this.interval = interval;
        Duration half = interval.dividedBy(2);
        this.window = half.compareTo(Duration.ofMinutes(15)) < 0 ? half : Duration.ofMinutes(15);
        this.maxReminders = maxReminders;
        this.escalate = escalate;
        this.escalateAfter = escalateAfter;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    /** Sends everything that is due now in companies that are within working hours; returns the follow-ups handled. */
    public int sendDue() {
        List<Integer> tenants = jdbc.queryForList("""
                SELECT DISTINCT tenant_id FROM tasks
                WHERE next_email_at <= now() AND completed_at IS NULL AND deleted_at IS NULL
                """, Integer.class);
        int total = 0;
        for (int tenantId : tenants) {
            Company company = company(tenantId);
            if (!company.active()) {
                jdbc.update("UPDATE tasks SET next_email_at = NULL WHERE tenant_id = ? AND next_email_at IS NOT NULL", tenantId);
            } else if (company.hours().isOpen(Instant.now())) {
                Batch batch;
                do {
                    batch = tx.execute(status -> sendBatch(company));
                    total += batch == null ? 0 : batch.handled();
                    // Due follow-ups are claimed first, so a full batch that handled nothing means none is left
                } while (batch != null && batch.found() == BATCH && batch.handled() > 0);
            }
        }
        return total;
    }

    private Batch sendBatch(Company company) {
        // Everyone with an email due now, with each of their follow-ups that may travel in it: what is due,
        // what falls due within the window, and their overdue follow-ups still in the email cycle
        List<FollowUp> found = jdbc.query("""
                SELECT t.id, t.assignee_id, t.title, t.due_at, t.emails_sent, t.next_email_at, t.alerted_at,
                       coalesce(d.title, a.name, trim(c.first_name || ' ' || coalesce(c.last_name, ''))) AS about,
                       da.name AS deal_account
                FROM tasks t
                LEFT JOIN deals d ON d.id = t.deal_id
                LEFT JOIN accounts da ON da.id = d.account_id
                LEFT JOIN accounts a ON a.id = t.account_id
                LEFT JOIN contacts c ON c.id = t.contact_id
                WHERE t.tenant_id = ? AND t.completed_at IS NULL AND t.deleted_at IS NULL AND t.next_email_at IS NOT NULL
                  AND (t.next_email_at <= now() + make_interval(secs => ?) OR t.due_at < now())
                  AND t.assignee_id IN (SELECT assignee_id FROM tasks
                                        WHERE tenant_id = ? AND next_email_at <= now()
                                          AND completed_at IS NULL AND deleted_at IS NULL)
                ORDER BY t.next_email_at <= now() DESC, t.due_at LIMIT ? FOR UPDATE OF t SKIP LOCKED
                """,
                (rs, i) -> {
                    String about = rs.getString("about");
                    String dealAccount = rs.getString("deal_account");
                    Timestamp alerted = rs.getTimestamp("alerted_at");
                    return new FollowUp(rs.getLong("id"), rs.getLong("assignee_id"), rs.getString("title"),
                            rs.getTimestamp("due_at").toInstant(), rs.getInt("emails_sent"),
                            rs.getTimestamp("next_email_at").toInstant(), alerted == null ? null : alerted.toInstant(),
                            about != null && dealAccount != null ? about + " (" + dealAccount + ")" : about);
                },
                company.id(), window.toSeconds(), company.id(), BATCH);
        if (found.isEmpty()) {
            return new Batch(0, 0);
        }
        Map<Long, Person> people = people(company.id());
        Instant now = Instant.now();
        Map<Person, List<Item>> byRecipient = new LinkedHashMap<>();
        List<Object[]> updates = new ArrayList<>();

        // First what is due now. Only the people that gets an email for are sent anything early.
        Set<Long> getsEmail = new HashSet<>();
        for (FollowUp task : found) {
            if (!task.nextEmailAt().isAfter(now)) {
                plan(task, people, now, false, updates, byRecipient);
            }
        }
        byRecipient.keySet().forEach(p -> getsEmail.add(p.id()));
        for (FollowUp task : found) {
            if (task.nextEmailAt().isAfter(now) && getsEmail.contains(task.assigneeId())) {
                plan(task, people, now, true, updates, byRecipient);
            }
        }

        jdbc.batchUpdate("UPDATE tasks SET emails_sent = ?, next_email_at = ?, alerted_at = ? WHERE id = ?", updates);
        byRecipient.forEach((to, items) -> outbox.enqueue(company.id(), to.id(), to.email(), subject(items),
                body(company, to, items), dedupeKey(to, items)));
        return new Batch(found.size(), updates.size());
    }

    /**
     * Works out a follow-up's next email: adds it to its recipients' lists and its new state to
     * {@code updates}. {@code early}: it is not due yet and only travels with another email to its
     * assignee, so nothing is sent that they turned off, and an escalation is not brought forward but
     * listed for the assignee instead.
     */
    private void plan(FollowUp task, Map<Long, Person> people, Instant now, boolean early,
                      List<Object[]> updates, Map<Person, List<Item>> byRecipient) {
        Person assignee = people.get(task.assigneeId());
        int sent = task.emailsSent();
        Kind kind = task.dueAt().isAfter(now) ? Kind.DUE_SOON
                : sent == 0 ? Kind.ALERT
                : sent <= maxReminders ? Kind.REMINDER
                : Kind.ESCALATION;
        List<Person> escalateTo = escalate ? escalationTargets(assignee, people) : List.of();
        String tellWho = escalateTo.isEmpty() ? null
                : Long.valueOf(escalateTo.get(0).id()).equals(assignee.managerId()) ? "your manager" : "the admins";

        if (early && kind == Kind.ESCALATION) {
            if (assignee.active() && assignee.reminders()) {
                add(byRecipient, new Item(Kind.STILL_OPEN, task, assignee, assignee, false,
                        tellWho == null ? null : task.nextEmailAt(), tellWho));
            }
            return;
        }
        boolean wanted = switch (kind) {
            case DUE_SOON -> assignee.dueSoon();
            case REMINDER -> assignee.reminders();
            default -> true;
        };
        // A reminder travels early only once it is at least half an interval since its last email, so nobody
        // gets a reminder minutes after the alert about the same follow-up
        boolean tooSoon = kind == Kind.REMINDER && task.nextEmailAt().isAfter(now.plus(interval.dividedBy(2)));
        if (early && (!wanted || tooSoon)) {
            return;
        }

        int after = kind == Kind.DUE_SOON ? sent : sent + 1;
        Instant alerted = kind == Kind.ALERT || task.alertedAt() == null ? now : task.alertedAt();
        Instant next = null;
        if (assignee.active() && (kind == Kind.ALERT || kind == Kind.REMINDER)) {
            if (after <= maxReminders) {
                next = now.plus(interval);
            } else if (tellWho != null) {
                // Never sooner than one interval after the last reminder: a reminder that waited for the
                // next working morning is not followed minutes later by the email to the manager
                Instant at = alerted.plus(escalateAfter);
                Instant floor = kind == Kind.REMINDER ? now.plus(interval) : now;
                next = at.isBefore(floor) ? floor : at;
            }
        }
        Instant alertedAfter = kind == Kind.DUE_SOON ? task.alertedAt() : alerted;
        updates.add(new Object[] {after, next == null ? null : Timestamp.from(next),
                alertedAfter == null ? null : Timestamp.from(alertedAfter), task.id()});

        if (!assignee.active() || !wanted) {
            return;
        }
        if (kind == Kind.ESCALATION) {
            escalateTo.forEach(to -> add(byRecipient, new Item(kind, task, assignee, to, false, null, tellWho)));
            return;
        }
        boolean last = kind == Kind.REMINDER && after > maxReminders;
        Instant escalateAt = tellWho == null ? null
                : kind == Kind.ALERT ? plannedEscalation(now)
                : last ? next
                : null;
        add(byRecipient, new Item(kind, task, assignee, assignee, last, escalateAt, tellWho));
    }

    private static void add(Map<Person, List<Item>> byRecipient, Item item) {
        byRecipient.computeIfAbsent(item.to(), p -> new ArrayList<>()).add(item);
    }

    /** When the manager hears of a follow-up whose overdue alert goes out now, if no email has to wait. */
    private Instant plannedEscalation(Instant alertSent) {
        if (maxReminders == 0) {
            return alertSent.plus(escalateAfter);
        }
        Duration viaReminders = interval.multipliedBy(maxReminders + 1L);
        return alertSent.plus(viaReminders.compareTo(escalateAfter) > 0 ? viaReminders : escalateAfter);
    }

    /**
     * Who is told when a follow-up stays undone: the manager of the assignee's team; when there is none
     * (or it is the assignee themselves, or they have left), the company's admins other than the assignee.
     */
    private static List<Person> escalationTargets(Person assignee, Map<Long, Person> people) {
        Person manager = assignee.managerId() == null ? null : people.get(assignee.managerId());
        if (manager != null && manager.id() != assignee.id() && manager.active()) {
            return List.of(manager);
        }
        return people.values().stream().filter(p -> p.admin() && p.active() && p.id() != assignee.id()).toList();
    }

    // --- Writing the email ------------------------------------------------------------------------

    private static String subject(List<Item> items) {
        if (items.size() == 1) {
            Item item = items.get(0);
            String title = item.task().title();
            return switch (item.kind()) {
                case DUE_SOON -> "Due soon: " + title;
                case ALERT -> "Overdue follow-up: " + title;
                case REMINDER -> "Reminder: follow-up still pending: " + title;
                case STILL_OPEN -> "Still overdue: " + title;
                case ESCALATION -> (item.toAdmins() ? "Overdue follow-up of " + item.assignee().name() + ": " + title
                        : "Overdue in your team: " + title + " (" + item.assignee().name() + ")");
            };
        }
        if (items.stream().allMatch(i -> i.kind() == Kind.ESCALATION)) {
            return items.size() + (items.stream().allMatch(Item::toAdmins) ? " overdue follow-ups" : " overdue follow-ups in your team");
        }
        return items.size() + " follow-ups need your attention";
    }

    /** Plain text: readable in every mail client, never blocked as "suspicious HTML". Times are in the company's zone. */
    private String body(Company company, Person to, List<Item> items) {
        List<String> lines = new ArrayList<>(List.of("Hi " + to.firstName() + ",", ""));
        if (items.size() == 1) {
            Item item = items.get(0);
            lines.add(intro(item));
            lines.add("");
            describe(lines, company, item, "  ", true);
        } else {
            lines.add(items.stream().allMatch(i -> i.kind() == Kind.ESCALATION)
                    ? "These follow-ups are still not done" + despite() + ":"
                    : "These follow-ups need attention:");
            Map<Kind, List<Item>> sections = new EnumMap<>(Kind.class);
            items.stream().sorted(Comparator.comparing(i -> i.task().dueAt()))
                    .forEach(i -> sections.computeIfAbsent(i.kind(), k -> new ArrayList<>()).add(i));
            int listed = 0;
            for (Kind kind : List.of(Kind.ALERT, Kind.REMINDER, Kind.STILL_OPEN, Kind.ESCALATION, Kind.DUE_SOON)) {
                List<Item> section = sections.get(kind);
                if (section == null || listed >= MAX_LISTED) {
                    continue;
                }
                lines.add("");
                lines.add(heading(kind) + " (" + section.size() + ")");
                for (Item item : section) {
                    if (listed++ >= MAX_LISTED) {
                        break;
                    }
                    describe(lines, company, item, "  ", false);
                }
            }
            if (items.size() > MAX_LISTED) {
                lines.add("");
                lines.add("...and " + (items.size() - MAX_LISTED) + " more: " + publicUrl + "/follow-ups?view=OVERDUE");
            }
        }
        lines.addAll(List.of("", "Times are in " + company.zone().getId() + "."));
        if (items.stream().anyMatch(i -> i.kind() != Kind.ESCALATION)) {
            lines.add("Marking a follow-up done or changing its due time stops its emails.");
        }
        lines.addAll(List.of("",
                "You get this email from Pipewise (" + company.name() + "). To choose which follow-up emails you get,",
                "open Pipewise and click \"Email preferences\" under your name."));
        return String.join("\n", lines);
    }

    /** ", despite 1 reminder to the person it is assigned to", or nothing when no reminders are sent. */
    private String despite() {
        return maxReminders == 0 ? ""
                : ", despite " + maxReminders + (maxReminders == 1 ? " reminder" : " reminders") + " to the person they are assigned to";
    }

    private String intro(Item item) {
        FollowUp task = item.task();
        return switch (item.kind()) {
            case DUE_SOON -> "This follow-up is due in " + span(Instant.now(), task.dueAt()) + ":";
            case ALERT -> "This follow-up is now overdue:";
            case REMINDER -> "Reminder: this follow-up is still not done (it is " + span(task.dueAt(), Instant.now()) + " late):";
            case STILL_OPEN -> "This follow-up is still overdue:";
            case ESCALATION -> item.assignee().name() + "'s follow-up is still not done, " + span(task.dueAt(), Instant.now())
                    + " after it was due" + (maxReminders == 0 ? ":"
                            : ", despite " + maxReminders + (maxReminders == 1 ? " reminder:" : " reminders:"));
        };
    }

    private static String heading(Kind kind) {
        return switch (kind) {
            case ALERT -> "Overdue now";
            case REMINDER -> "Still not done";
            case STILL_OPEN -> "Still overdue";
            case ESCALATION -> "Overdue, not done by the person it is assigned to";
            case DUE_SOON -> "Due soon";
        };
    }

    private void describe(List<String> lines, Company company, Item item, String indent, boolean single) {
        FollowUp task = item.task();
        lines.add(indent + (single ? "" : "- ") + EmailOutbox.oneLine(task.title(), 255)
                + (item.kind() == Kind.ESCALATION && !single ? " (" + item.assignee().name() + ")" : ""));
        String more = single ? indent : indent + "  ";
        lines.add(more + "Due: " + when(company, task.dueAt()) + (single ? " (" + company.zone().getId() + ")" : ""));
        if (task.about() != null) {
            lines.add(more + "About: " + task.about());
        }
        // Emails wait for working hours, so a time outside them would be wrong: the manager hears of it next morning
        String by = item.escalateAt() == null ? null : company.hours().isOpen(item.escalateAt())
                ? "by about " + when(company, item.escalateAt()) : "by the start of the next working day";
        switch (item.kind()) {
            case ALERT -> {
                if (by != null) {
                    lines.add(more + "If it is still not done " + by + ", " + item.tellWho() + " will be told.");
                }
            }
            case REMINDER -> {
                if (item.lastReminder()) {
                    lines.add(more + (by != null
                            ? "This is the last reminder; if it is still not done " + by + ", " + item.tellWho() + " will be told."
                            : "This is the last reminder for it."));
                }
            }
            case STILL_OPEN -> {
                if (by != null) {
                    lines.add(more + "If it is still not done " + by + ", " + item.tellWho() + " will be told.");
                }
            }
            case ESCALATION -> {
                if (item.toAdmins()) {
                    lines.add(more + item.assignee().name() + " has no team manager, so the admins are told.");
                }
            }
            default -> { }
        }
        lines.add(more + "Open it: " + publicUrl + "/tasks/" + task.id());
    }

    private static String when(Company company, Instant at) {
        return at.atZone(company.zone()).format(DUE.withLocale(company.locale()));
    }

    /** "45 minutes", "3 hours", "2 days": how long from one moment to another, rounded down. */
    static String span(Instant from, Instant to) {
        long minutes = Math.max(1, Duration.between(from, to).toMinutes());
        if (minutes < 60) {
            return minutes + (minutes == 1 ? " minute" : " minutes");
        }
        long hours = minutes / 60;
        if (hours < 48) {
            return hours + (hours == 1 ? " hour" : " hours");
        }
        return hours / 24 + " days";
    }

    /** The same follow-ups at the same step always give the same key, so a repeated run cannot send twice. */
    private static String dedupeKey(Person to, List<Item> items) {
        StringBuilder key = new StringBuilder().append(to.id());
        items.forEach(i -> key.append('|').append(i.task().id()).append(':').append(i.kind()).append(':')
                .append(i.task().emailsSent()).append(':').append(i.task().dueAt().getEpochSecond()));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.toString().getBytes(StandardCharsets.UTF_8));
            return "followups:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- Loading ----------------------------------------------------------------------------------

    private Company company(int tenantId) {
        return jdbc.queryForObject("""
                SELECT name, timezone, locale, active, workday_start_minute, workday_end_minute, work_days
                FROM tenants WHERE id = ?
                """,
                (rs, i) -> {
                    ZoneId zone = ZoneId.of(rs.getString("timezone"));
                    return new Company(tenantId, rs.getString("name"), zone, Locale.forLanguageTag(rs.getString("locale")),
                            rs.getBoolean("active"), new WorkingHours(zone, rs.getInt("workday_start_minute"),
                            rs.getInt("workday_end_minute"), rs.getInt("work_days")));
                },
                tenantId);
    }

    private Map<Long, Person> people(int tenantId) {
        Map<Long, Person> people = new LinkedHashMap<>();
        jdbc.query("""
                SELECT u.id, u.email, u.name, u.active, u.role = 'ADMIN' AS admin, u.email_due_soon, u.email_reminders,
                       tm.manager_id
                FROM users u LEFT JOIN teams tm ON tm.id = u.team_id
                WHERE u.tenant_id = ?
                ORDER BY u.id
                """,
                rs -> {
                    people.put(rs.getLong("id"), new Person(rs.getLong("id"), rs.getString("email"), rs.getString("name"),
                            rs.getBoolean("active"), rs.getBoolean("admin"), rs.getBoolean("email_due_soon"),
                            rs.getBoolean("email_reminders"), (Long) rs.getObject("manager_id")));
                },
                tenantId);
        return people;
    }
}
