package com.crm.reporting;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
import com.crm.identity.Tenant;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.security.CurrentUser;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The month at a glance, per person and for the whole team: wins against target, activity,
 * follow-up discipline and open pipeline. The month runs from the 1st to the 1st in the company's
 * time zone, and a won deal counts for whoever closed it, even if it was reassigned since.
 *
 * <p>Computed directly from the source tables with aggregate queries on purpose: each one reads a
 * narrow, tenant-first index, so they stay fast well past the expected volumes (see ADR 0008, with
 * measurements). Rollup tables are the next step if that ever stops being true, and the API would
 * not change.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final NamedParameterJdbcTemplate jdbc;
    private final UserRepository users;
    private final AccessScopes scopes;
    private final CurrentTenant tenant;

    public DashboardController(NamedParameterJdbcTemplate jdbc, UserRepository users, AccessScopes scopes,
                               CurrentTenant tenant) {
        this.jdbc = jdbc;
        this.users = users;
        this.scopes = scopes;
        this.tenant = tenant;
    }

    /** One person's month, or the team total ({@code userId} null). Money in minor units. */
    public record Row(Long userId, String name, long dealsWon, long wonMinor, Long targetRevenueMinor,
                      Integer targetDealsWon, long dealsLost, long dealsCreated, long calls, long meetings, long emails,
                      long notes, long followUpsDone, long followUpsOverdue, long openDeals, long pipelineMinor,
                      long weightedPipelineMinor) {}

    public record Dashboard(String month, String currency, String timezone, Row team, List<Row> people) {}

    @GetMapping
    @Transactional(readOnly = true)
    public Dashboard dashboard(@AuthenticationPrincipal CurrentUser me,
                               @RequestParam(required = false) YearMonth month,
                               @RequestParam(required = false) Long teamId) {
        Tenant t = tenant.get();
        ZoneId zone = ZoneId.of(t.getTimezone());
        YearMonth m = month != null ? month : YearMonth.now(zone);
        AccessScope scope = scopes.of(me);
        List<User> people = users.findAllByOrderByNameAsc().stream()
                .filter(u -> u.isActive() && scope.includes(u.getId()))
                .filter(u -> teamId == null || teamId.equals(u.getTeamId()))
                .toList();
        if (people.isEmpty()) {
            return new Dashboard(m.toString(), t.getCurrency().trim(), zone.getId(), empty(null, "Team"), List.of());
        }

        Map<String, Object> p = new HashMap<>();
        p.put("tenant", t.getId());
        p.put("users", people.stream().map(User::getId).toList());
        p.put("from", Timestamp.from(m.atDay(1).atStartOfDay(zone).toInstant()));
        p.put("to", Timestamp.from(m.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()));
        p.put("month", Date.valueOf(m.atDay(1)));

        Map<Long, long[]> won = sums("""
                SELECT closed_by, count(*), sum(amount_minor) FROM deals
                WHERE tenant_id = :tenant AND closed_by IN (:users) AND closed_at >= :from AND closed_at < :to
                  AND deleted_at IS NULL GROUP BY closed_by""", p, 2);
        Map<Long, long[]> lost = sums("""
                SELECT owner_id, count(*) FROM deals
                WHERE tenant_id = :tenant AND owner_id IN (:users) AND closed_at >= :from AND closed_at < :to
                  AND closed_by IS NULL AND deleted_at IS NULL GROUP BY owner_id""", p, 1);
        Map<Long, long[]> created = sums("""
                SELECT created_by, count(*) FROM deals
                WHERE tenant_id = :tenant AND created_by IN (:users) AND created_at >= :from AND created_at < :to
                  AND deleted_at IS NULL GROUP BY created_by""", p, 1);
        Map<Long, long[]> activity = sums("""
                SELECT user_id, count(*) FILTER (WHERE type = 'CALL'), count(*) FILTER (WHERE type = 'MEETING'),
                       count(*) FILTER (WHERE type = 'EMAIL'), count(*) FILTER (WHERE type = 'NOTE')
                FROM activities
                WHERE tenant_id = :tenant AND user_id IN (:users) AND occurred_at >= :from AND occurred_at < :to
                  AND deleted_at IS NULL GROUP BY user_id""", p, 4);
        Map<Long, long[]> done = sums("""
                SELECT assignee_id, count(*) FROM tasks
                WHERE tenant_id = :tenant AND assignee_id IN (:users) AND completed_at >= :from AND completed_at < :to
                  AND deleted_at IS NULL GROUP BY assignee_id""", p, 1);
        Map<Long, long[]> overdue = sums("""
                SELECT assignee_id, count(*) FROM tasks
                WHERE tenant_id = :tenant AND assignee_id IN (:users) AND completed_at IS NULL AND deleted_at IS NULL
                  AND due_at < now() GROUP BY assignee_id""", p, 1);
        Map<Long, long[]> pipeline = sums("""
                SELECT d.owner_id, count(*), sum(d.amount_minor), sum(d.amount_minor * s.probability / 100)
                FROM deals d JOIN pipeline_stages s ON s.id = d.stage_id
                WHERE d.tenant_id = :tenant AND d.owner_id IN (:users) AND d.closed_at IS NULL AND d.deleted_at IS NULL
                GROUP BY d.owner_id""", p, 3);
        Map<Long, long[]> targets = sums("""
                SELECT user_id, revenue_minor, deals_won FROM monthly_targets
                WHERE tenant_id = :tenant AND user_id IN (:users) AND month = :month""", p, 2);

        List<Row> rows = people.stream().map(u -> {
            long id = u.getId();
            long[] w = won.getOrDefault(id, new long[2]);
            long[] a = activity.getOrDefault(id, new long[4]);
            long[] pl = pipeline.getOrDefault(id, new long[3]);
            long[] tg = targets.get(id);
            return new Row(id, u.getName(), w[0], w[1], tg == null ? null : tg[0], tg == null ? null : (int) tg[1],
                    one(lost, id), one(created, id), a[0], a[1], a[2], a[3], one(done, id), one(overdue, id),
                    pl[0], pl[1], pl[2]);
        }).toList();
        return new Dashboard(m.toString(), t.getCurrency().trim(), zone.getId(), total(rows), rows);
    }

    /** Runs a "key, n1, n2 ..." aggregate into a map of key → numbers. */
    private Map<Long, long[]> sums(String sql, Map<String, Object> params, int columns) {
        Map<Long, long[]> result = new LinkedHashMap<>();
        jdbc.query(sql, params, rs -> {
            long[] values = new long[columns];
            for (int i = 0; i < columns; i++) {
                values[i] = rs.getLong(i + 2);
            }
            result.put(rs.getLong(1), values);
        });
        return result;
    }

    private static long one(Map<Long, long[]> map, long id) {
        long[] v = map.get(id);
        return v == null ? 0 : v[0];
    }

    private static Row total(List<Row> rows) {
        boolean anyRevenueTarget = rows.stream().anyMatch(r -> r.targetRevenueMinor() != null);
        boolean anyDealsTarget = rows.stream().anyMatch(r -> r.targetDealsWon() != null);
        return new Row(null, "Team",
                rows.stream().mapToLong(Row::dealsWon).sum(), rows.stream().mapToLong(Row::wonMinor).sum(),
                anyRevenueTarget ? rows.stream().map(Row::targetRevenueMinor).filter(Objects::nonNull).mapToLong(Long::longValue).sum() : null,
                anyDealsTarget ? rows.stream().map(Row::targetDealsWon).filter(Objects::nonNull).mapToInt(Integer::intValue).sum() : null,
                rows.stream().mapToLong(Row::dealsLost).sum(), rows.stream().mapToLong(Row::dealsCreated).sum(),
                rows.stream().mapToLong(Row::calls).sum(), rows.stream().mapToLong(Row::meetings).sum(),
                rows.stream().mapToLong(Row::emails).sum(), rows.stream().mapToLong(Row::notes).sum(),
                rows.stream().mapToLong(Row::followUpsDone).sum(), rows.stream().mapToLong(Row::followUpsOverdue).sum(),
                rows.stream().mapToLong(Row::openDeals).sum(), rows.stream().mapToLong(Row::pipelineMinor).sum(),
                rows.stream().mapToLong(Row::weightedPipelineMinor).sum());
    }

    private static Row empty(Long id, String name) {
        return new Row(id, name, 0, 0, null, null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
