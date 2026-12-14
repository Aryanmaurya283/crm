package com.crm.live;

import com.crm.activity.Task;
import com.crm.activity.TaskRepository;
import com.crm.identity.CurrentTenant;
import com.crm.identity.Tenant;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.sales.Records;
import com.crm.sales.settings.PipelineStage;
import com.crm.sales.settings.StageRepository;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog.Recorded;
import com.crm.shared.events.EventType;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Turns stored events into feed lines. Names are looked up in one query per kind for the whole batch. */
@Component
public class FeedFormatter {

    /**
     * What appears in the feed: the sales work itself. Logins, password changes and settings stay
     * in the audit trail only.
     */
    public static final Set<EventType> FEED_TYPES = EnumSet.of(
            EventType.ACCOUNT_CREATED, EventType.ACCOUNT_UPDATED, EventType.ACCOUNT_DELETED, EventType.ACCOUNT_RESTORED,
            EventType.ACCOUNT_REASSIGNED,
            EventType.CONTACT_CREATED, EventType.CONTACT_UPDATED, EventType.CONTACT_DELETED, EventType.CONTACT_RESTORED,
            EventType.CONTACT_REASSIGNED,
            EventType.DEAL_CREATED, EventType.DEAL_UPDATED, EventType.DEAL_STAGE_CHANGED, EventType.DEAL_WON,
            EventType.DEAL_LOST, EventType.DEAL_REOPENED, EventType.DEAL_DELETED, EventType.DEAL_RESTORED,
            EventType.DEAL_REASSIGNED,
            EventType.ACTIVITY_LOGGED,
            EventType.TASK_CREATED, EventType.TASK_COMPLETED, EventType.TASK_REOPENED, EventType.TASK_OVERDUE, EventType.SLA_BREACHED,
            EventType.TARGET_SET, EventType.RECORDS_IMPORTED, EventType.RECORDS_EXPORTED, EventType.RECORDS_HANDED_OVER);

    private final UserRepository users;
    private final Records records;
    private final TaskRepository tasks;
    private final StageRepository stages;
    private final CurrentTenant tenant;

    public FeedFormatter(UserRepository users, Records records, TaskRepository tasks, StageRepository stages,
                         CurrentTenant tenant) {
        this.users = users;
        this.records = records;
        this.tasks = tasks;
        this.stages = stages;
        this.tenant = tenant;
    }

    /**
     * Whose work an event is: its actor, or for system events (an overdue follow-up) the assignee.
     * Feed visibility follows the same access scope as records: a manager sees their team's work.
     */
    public static Long subjectUser(Recorded e) {
        if (e.actorId() != null) {
            return e.actorId();
        }
        Object assignee = e.payload() == null ? null : e.payload().get("assigneeId");
        return assignee instanceof Number n ? n.longValue() : null;
    }

    /** Must run with the event's tenant in context. */
    @Transactional(readOnly = true)
    public List<FeedItem> format(List<Recorded> events) {
        Names names = names(events);
        return events.stream().map(e -> new FeedItem(e.id(), e.createdAt(), e.type(), e.entityType(), e.entityId(),
                e.actorId(), names.user(e.actorId()), summary(e, names))).toList();
    }

    private record Names(Map<Long, String> users, Map<Long, String> accounts, Map<Long, String> contacts,
                         Map<Long, String> deals, Map<Long, String> tasks, Map<Long, String> stages, Tenant tenant) {
        String user(Long id) {
            return id == null ? null : users.getOrDefault(id, "Someone");
        }
    }

    private Names names(List<Recorded> events) {
        Map<Long, String> userNames = users.findAllById(ids(events, e -> Arrays.asList(e.actorId(), of(e, EntityType.USER),
                        num(e, "to"), num(e, "from"), num(e, "assigneeId"), num(e, "userId"))))
                .stream().collect(Collectors.toMap(User::getId, User::getName));
        Map<Long, String> taskTitles = new HashMap<>();
        tasks.findAllById(ids(events, e -> Arrays.asList(e.entityType() == EntityType.TASK ? e.entityId() : null)))
                .forEach((Task t) -> taskTitles.put(t.getId(), t.getTitle()));
        Map<Long, String> stageNames = stages.findAll().stream()
                .collect(Collectors.toMap(s -> s.getId().longValue(), PipelineStage::getName));
        return new Names(userNames,
                records.accountNames(ids(events, e -> Arrays.asList(of(e, EntityType.ACCOUNT), num(e, "accountId")))),
                records.contactNames(ids(events, e -> Arrays.asList(of(e, EntityType.CONTACT), num(e, "contactId")))),
                records.dealTitles(ids(events, e -> Arrays.asList(of(e, EntityType.DEAL), num(e, "dealId")))),
                taskTitles, stageNames, tenant.get());
    }

    private static String summary(Recorded e, Names n) {
        Object workflow = e.payload() == null ? null : e.payload().get("workflow");
        String who = e.actorId() != null ? n.user(e.actorId()) + " "
                : workflow != null ? "The workflow \"" + workflow + "\" " : "";
        Long id = e.entityId();
        return switch (e.type()) {
            case ACCOUNT_CREATED -> who + "added the account " + n.accounts().get(id);
            case ACCOUNT_UPDATED -> who + "updated the account " + n.accounts().get(id);
            case ACCOUNT_DELETED -> who + "deleted the account " + n.accounts().get(id);
            case ACCOUNT_RESTORED -> who + "restored the account " + n.accounts().get(id);
            case ACCOUNT_REASSIGNED -> who + "gave the account " + n.accounts().get(id) + " to " + n.user(num(e, "to"));
            case CONTACT_CREATED -> who + "added the contact " + n.contacts().get(id);
            case CONTACT_UPDATED -> who + "updated the contact " + n.contacts().get(id);
            case CONTACT_DELETED -> who + "deleted the contact " + n.contacts().get(id);
            case CONTACT_RESTORED -> who + "restored the contact " + n.contacts().get(id);
            case CONTACT_REASSIGNED -> who + "gave the contact " + n.contacts().get(id) + " to " + n.user(num(e, "to"));
            case DEAL_CREATED -> who + "created the deal " + n.deals().get(id) + money(e, n);
            case DEAL_UPDATED -> who + "updated the deal " + n.deals().get(id);
            case DEAL_STAGE_CHANGED -> who + "moved " + n.deals().get(id) + " to " + n.stages().get(num(e, "to"));
            case DEAL_WON -> who + "won " + n.deals().get(id) + money(e, n);
            case DEAL_LOST -> who + "lost " + n.deals().get(id);
            case DEAL_REOPENED -> who + "reopened " + n.deals().get(id);
            case DEAL_DELETED -> who + "deleted the deal " + n.deals().get(id);
            case DEAL_RESTORED -> who + "restored the deal " + n.deals().get(id);
            case DEAL_REASSIGNED -> who + "gave the deal " + n.deals().get(id) + " to " + n.user(num(e, "to"));
            case ACTIVITY_LOGGED -> who + "logged " + activity(e) + " on " + subject(e, n);
            case TASK_CREATED -> who + "planned the follow-up \"" + n.tasks().get(id) + "\"";
            case TASK_COMPLETED -> who + "completed \"" + n.tasks().get(id) + "\"";
            case TASK_REOPENED -> who + "reopened \"" + n.tasks().get(id) + "\"";
            case TASK_OVERDUE -> n.user(num(e, "assigneeId")) + "'s follow-up \"" + n.tasks().get(id) + "\" is overdue";
            case SLA_BREACHED -> n.user(num(e, "assigneeId")) + "'s deal " + n.deals().get(id) + " missed its SLA: "
                    + e.payload().get("label");
            case TARGET_SET -> who + "set the target for " + n.user(num(e, "userId"));
            case RECORDS_IMPORTED -> who + "imported " + e.payload().get("created") + " contacts";
            case RECORDS_EXPORTED -> who + "exported " + e.payload().get("rows") + " " + e.payload().get("kind");
            case RECORDS_HANDED_OVER -> who + "handed " + n.user(id) + "'s open work to " + n.user(num(e, "to"));
            default -> who + e.type().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private static String activity(Recorded e) {
        Object type = e.payload() == null ? null : e.payload().get("type");
        return switch (String.valueOf(type)) {
            case "CALL" -> "a call";
            case "MEETING" -> "a meeting";
            case "EMAIL" -> "an email";
            default -> "a note";
        };
    }

    private static String subject(Recorded e, Names n) {
        Long deal = num(e, "dealId");
        if (deal != null) {
            return n.deals().get(deal);
        }
        Long contact = num(e, "contactId");
        return contact != null ? n.contacts().get(contact) : n.accounts().get(num(e, "accountId"));
    }

    /** " (₹50,000.00)" in the company's locale; Indian grouping for en-IN. */
    private static String money(Recorded e, Names n) {
        Long minor = num(e, "amountMinor");
        if (minor == null) {
            return "";
        }
        return " (" + com.crm.shared.Money.format(minor, n.tenant().getCurrency(), Locale.forLanguageTag(n.tenant().getLocale())) + ")";
    }

    private static Long of(Recorded e, EntityType type) {
        return e.entityType() == type ? e.entityId() : null;
    }

    private static Long num(Recorded e, String key) {
        Object v = e.payload() == null ? null : e.payload().get(key);
        return v instanceof Number number ? number.longValue() : null;
    }

    private static Collection<Long> ids(List<Recorded> events, Function<Recorded, List<Long>> pick) {
        return events.stream().flatMap(e -> pick.apply(e).stream()).filter(Objects::nonNull).collect(Collectors.toSet());
    }
}
