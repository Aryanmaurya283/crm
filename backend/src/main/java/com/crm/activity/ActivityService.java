package com.crm.activity;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.Permission;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.Records;
import com.crm.sales.Records.Links;
import com.crm.sales.SalesRecord;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.persistence.JpqlQuery;
import com.crm.shared.web.ApiException;
import com.crm.shared.web.CursorPage;
import com.crm.shared.web.CursorPage.Cursor;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ActivityService {

    /** Allows for clocks on phones and laptops running a little fast. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    private final ActivityRepository activities;
    private final Records records;
    private final AccessScopes scopes;
    private final EventLog events;
    private final EntityManager em;

    public ActivityService(ActivityRepository activities, Records records, AccessScopes scopes, EventLog events,
                           EntityManager em) {
        this.activities = activities;
        this.records = records;
        this.scopes = scopes;
        this.events = events;
        this.em = em;
    }

    /** {@code occurredAt} defaults to now; something that has not happened yet is a follow-up, not an activity. */
    public record ActivityInput(@NotNull ActivityType type,
                                @NotBlank @Size(max = 20000) String body,
                                Instant occurredAt,
                                @Min(0) @Max(1440) Integer durationMin,
                                Long accountId,
                                Long contactId,
                                Long dealId) {}

    public record ListFilter(Long accountId, Long contactId, Long dealId, Long userId, ActivityType type, String cursor,
                             Integer limit) {}

    /**
     * Two ways to read: a record's timeline (everything logged on an account, contact or deal the
     * caller can see, whoever logged it, so a new owner sees the history), or by person (the
     * activities of users in the caller's scope).
     */
    @Transactional(readOnly = true)
    public CursorPage<ActivityView> list(CurrentUser me, ListFilter f) {
        AccessScope scope = scopes.of(me);
        int size = CursorPage.size(f.limit());
        JpqlQuery query = new JpqlQuery("select a from Activity a").where("a.deletedAt is null")
                .whereIfPresent(f.type(), "a.type = :type", "type")
                .whereIfPresent(f.userId(), "a.userId = :userId", "userId");
        if (f.accountId() != null) {
            records.account(scope, f.accountId());
            query.where("a.accountId = :accountId", "accountId", f.accountId());
        } else if (f.contactId() != null) {
            records.contact(scope, f.contactId());
            query.where("a.contactId = :contactId", "contactId", f.contactId());
        } else if (f.dealId() != null) {
            records.deal(scope, f.dealId());
            query.where("a.dealId = :dealId", "dealId", f.dealId());
        } else if (!scope.all()) {
            query.where("a.userId in :scope", "scope", scope.userIds());
        }
        Cursor after = Cursor.decode(f.cursor());
        if (after != null) {
            query.where("(a.occurredAt < :at or (a.occurredAt = :at and a.id < :id))", "at", after.at()).param("id", after.id());
        }
        List<Activity> rows = query.fetch(em, Activity.class, "a.occurredAt desc, a.id desc", size + 1);
        Names names = names(rows);
        return CursorPage.of(rows, size, a -> new Cursor(a.getOccurredAt(), a.getId()), a -> names.view(a));
    }

    public ActivityView log(CurrentUser me, ActivityInput in) {
        Links links = records.resolve(scopes.of(me), in.accountId(), in.contactId(), in.dealId());
        if (links.isEmpty()) {
            throw ApiException.badRequest("SUBJECT_REQUIRED", "Log the activity against an account, a contact or a deal.");
        }
        Activity activity = new Activity(me.id(), in.type(), occurredAt(in.occurredAt()), in.body().trim());
        activity.setDurationMin(in.durationMin());
        activity.link(links.accountId(), links.contactId(), links.dealId());
        activities.saveAndFlush(activity);

        Map<String, Object> payload = new HashMap<>();
        payload.put("type", activity.getType().name());
        putIfPresent(payload, "accountId", links.accountId());
        putIfPresent(payload, "contactId", links.contactId());
        putIfPresent(payload, "dealId", links.dealId());
        events.record(EventType.ACTIVITY_LOGGED, EntityType.ACTIVITY, activity.getId(), me.id(), payload);
        return names(List.of(activity)).view(activity);
    }

    /** Only the author (or an admin) may change what was logged, so the record of who did what stays trustworthy. */
    public ActivityView update(CurrentUser me, long id, ActivityInput in) {
        Activity activity = editable(me, id);
        Links links = records.resolve(scopes.of(me), in.accountId(), in.contactId(), in.dealId());
        if (links.isEmpty()) {
            throw ApiException.badRequest("SUBJECT_REQUIRED", "Log the activity against an account, a contact or a deal.");
        }
        Changes changes = new Changes();
        activity.setType(changes.track("type", activity.getType(), in.type()));
        activity.setBody(changes.track("body", activity.getBody(), in.body().trim()));
        activity.setOccurredAt(changes.track("occurredAt", activity.getOccurredAt(), occurredAt(in.occurredAt())));
        activity.setDurationMin(changes.track("durationMin", activity.getDurationMin(), in.durationMin()));
        changes.track("accountId", activity.getAccountId(), links.accountId());
        changes.track("contactId", activity.getContactId(), links.contactId());
        changes.track("dealId", activity.getDealId(), links.dealId());
        activity.link(links.accountId(), links.contactId(), links.dealId());
        if (!changes.isEmpty()) {
            activities.flush();
            events.record(EventType.ACTIVITY_UPDATED, EntityType.ACTIVITY, id, me.id(), changes.asPayload());
        }
        return names(List.of(activity)).view(activity);
    }

    public void delete(CurrentUser me, long id) {
        Activity activity = editable(me, id);
        activity.delete();
        events.record(EventType.ACTIVITY_DELETED, EntityType.ACTIVITY, id, me.id(), Map.of("type", activity.getType().name()));
    }

    private Activity editable(CurrentUser me, long id) {
        AccessScope scope = scopes.of(me);
        Activity activity = activities.findById(id).filter(a -> !a.isDeleted())
                .filter(a -> scope.includes(a.getUserId())
                        || records.anyVisible(scope, a.getAccountId(), a.getContactId(), a.getDealId()))
                .orElseThrow(() -> ApiException.notFound("Activity"));
        if (activity.getUserId() != me.id() && !me.can(Permission.VIEW_ALL_RECORDS)) {
            throw ApiException.forbidden("Only the person who logged this activity can change it.");
        }
        return activity;
    }

    private static Instant occurredAt(Instant requested) {
        Instant now = SalesRecord.now();
        if (requested == null) {
            return now;
        }
        if (requested.isAfter(now.plus(CLOCK_SKEW))) {
            throw ApiException.badRequest("OCCURRED_IN_FUTURE", "An activity is something that already happened. Plan future work as a follow-up.");
        }
        return requested.truncatedTo(ChronoUnit.MICROS);
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    private record Names(Map<Long, String> accounts, Map<Long, String> contacts, Map<Long, String> deals) {
        ActivityView view(Activity a) {
            return ActivityView.of(a, accounts.get(a.getAccountId()), contacts.get(a.getContactId()), deals.get(a.getDealId()));
        }
    }

    private Names names(List<Activity> rows) {
        return new Names(records.accountNames(rows.stream().map(Activity::getAccountId).toList()),
                records.contactNames(rows.stream().map(Activity::getContactId).toList()),
                records.dealTitles(rows.stream().map(Activity::getDealId).toList()));
    }
}
