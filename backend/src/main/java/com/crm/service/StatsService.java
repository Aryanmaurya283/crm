package com.crm.service;

import com.crm.domain.ActivityType;
import com.crm.domain.Role;
import com.crm.domain.User;
import com.crm.repo.FollowUpRepository;
import com.crm.repo.UserRepository;
import com.crm.service.StatsQueries.ActivityCounts;
import com.crm.service.StatsQueries.PipelineRow;
import com.crm.service.StatsQueries.RevenueRow;
import com.crm.web.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dashboard numbers for one marketing person or the whole team. The heavy lifting (counting, summing,
 * bucketing by day/week/month) happens in SQL via {@link StatsQueries}; this class shapes the results
 * and fills gaps (days with no activity still appear as zero).
 */
@Service
public class StatsService {

    public record Pipeline(long leads, long prospects, long clients, double conversionRate,
                           BigDecimal pipelineValue, BigDecimal revenueWon, BigDecimal revenueThisMonth) {

        static final Pipeline EMPTY = of(0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        static Pipeline of(long leads, long prospects, long clients, BigDecimal pipelineValue, BigDecimal revenueWon,
                           BigDecimal revenueThisMonth) {
            long total = leads + prospects + clients;
            double rate = total == 0 ? 0
                    : BigDecimal.valueOf(clients * 100.0 / total).setScale(1, RoundingMode.HALF_UP).doubleValue();
            return new Pipeline(leads, prospects, clients, rate, pipelineValue, revenueWon, revenueThisMonth);
        }

        static Pipeline from(PipelineRow r) {
            return of(r.leads(), r.prospects(), r.clients(), r.pipelineValue(), r.revenueWon(), r.revenueThisMonth());
        }

        static Pipeline sum(List<PipelineRow> rows) {
            return of(rows.stream().mapToLong(PipelineRow::leads).sum(),
                    rows.stream().mapToLong(PipelineRow::prospects).sum(),
                    rows.stream().mapToLong(PipelineRow::clients).sum(),
                    rows.stream().map(PipelineRow::pipelineValue).reduce(BigDecimal.ZERO, BigDecimal::add),
                    rows.stream().map(PipelineRow::revenueWon).reduce(BigDecimal.ZERO, BigDecimal::add),
                    rows.stream().map(PipelineRow::revenueThisMonth).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
    }

    public record ActivitySummary(long today, long thisWeek, long last30Days, Map<ActivityType, Long> byType30Days) {}

    public record Point(String key, String label, long count) {}

    public record RevenuePoint(String month, String label, BigDecimal revenue, long conversions) {}

    /** A date range chosen on the dashboard, inclusive of both days, in the business time zone. */
    public record Range(LocalDate from, LocalDate to) {
        public Range {
            if (from.isAfter(to)) {
                throw ApiException.badRequest("The start date must be on or before the end date");
            }
            if (from.plusYears(5).isBefore(to)) {
                throw ApiException.badRequest("Choose a range of at most 5 years");
            }
        }
    }

    /** What happened in the chosen range. */
    public record Period(LocalDate from, LocalDate to, long newClients, long conversions, BigDecimal revenue,
                         long activities) {
        static Period of(Range r, StatsQueries.PeriodRow row) {
            return new Period(r.from(), r.to(), row.newClients(), row.conversions(), row.revenue(), row.activities());
        }
    }

    public record PersonStats(Long userId, String name, String email, boolean active, Pipeline pipeline,
                              ActivitySummary activity, List<Point> daily, List<Point> weekly,
                              List<RevenuePoint> monthlyRevenue, long openFollowUps, long overdueFollowUps,
                              Instant lastActiveAt, Period period, List<Point> periodActivity,
                              List<StatsQueries.SourceRow> sources, TargetService.TargetProgress target) {}

    public record LeaderboardRow(Long userId, String name, boolean active, Pipeline pipeline,
                                 long activitiesThisWeek, long activitiesToday, Instant lastActiveAt,
                                 Period period, TargetService.TargetProgress target) {}

    public record TeamOverview(Pipeline pipeline, ActivitySummary activity, long marketingPersons,
                               long openFollowUps, long overdueFollowUps, List<LeaderboardRow> leaderboard,
                               List<RevenuePoint> monthlyRevenue, List<Point> daily, Period period,
                               List<Point> periodActivity, List<StatsQueries.SourceRow> sources,
                               TargetService.TargetProgress target) {}

    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("d MMM");
    private static final DateTimeFormatter MONTH_LABEL = DateTimeFormatter.ofPattern("MMM yy");

    private final UserRepository users;
    private final FollowUpRepository followUps;
    private final StatsQueries queries;
    private final TargetService targets;
    private final Clock clock;
    private final ZoneId zone;

    public StatsService(UserRepository users, FollowUpRepository followUps, StatsQueries queries,
                        TargetService targets, Clock clock, ZoneId businessZone) {
        this.users = users;
        this.followUps = followUps;
        this.queries = queries;
        this.targets = targets;
        this.clock = clock;
        this.zone = businessZone;
    }

    /** The default dashboard range: this month so far. */
    public Range defaultRange() {
        LocalDate today = LocalDate.now(clock.withZone(zone));
        return new Range(today.withDayOfMonth(1), today);
    }

    @Transactional(readOnly = true)
    public PersonStats person(Long userId, Range range) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        Window w = window();
        Instant from = startOf(range.from());
        Instant to = startOf(range.to().plusDays(1));
        List<PipelineRow> rows = queries.pipelineByOwner(userId, w.monthStart());
        ActivityCounts counts = queries.activityCountsByUser(userId, w.today(), w.weekAgo(), w.monthAgo())
                .getOrDefault(userId, ActivityCounts.ZERO);
        return new PersonStats(user.getId(), user.getName(), user.getEmail(), user.isActive(),
                rows.isEmpty() ? Pipeline.EMPTY : Pipeline.from(rows.get(0)),
                summary(counts, queries.activityByType(userId, w.monthAgo())),
                daily(userId, w), weekly(userId, w), monthlyRevenue(userId, 6, w),
                followUps.countByUserIdAndDoneFalse(userId),
                followUps.countByUserIdAndDoneFalseAndDueAtBefore(userId, clock.instant()),
                queries.lastActiveByUser(userId).get(userId),
                Period.of(range, queries.periodByUser(userId, from, to).getOrDefault(userId, StatsQueries.PeriodRow.ZERO)),
                series(userId, range), queries.sourceReport(userId, from, to),
                targets.progressByUser(YearMonth.from(w.date())).get(userId));
    }

    @Transactional(readOnly = true)
    public TeamOverview team(Range range) {
        Window w = window();
        Instant from = startOf(range.from());
        Instant to = startOf(range.to().plusDays(1));
        Map<Long, StatsQueries.PeriodRow> period = queries.periodByUser(null, from, to);
        Map<Long, TargetService.TargetProgress> progress = targets.progressByUser(YearMonth.from(w.date()));
        List<User> marketing = users.findByRoleOrderByName(Role.MARKETING);
        List<PipelineRow> rows = queries.pipelineByOwner(null, w.monthStart());
        Map<Long, ActivityCounts> counts = queries.activityCountsByUser(null, w.today(), w.weekAgo(), w.monthAgo());
        Map<Long, Instant> lastActive = queries.lastActiveByUser(null);

        List<LeaderboardRow> leaderboard = marketing.stream()
                .map(u -> {
                    Pipeline p = rows.stream().filter(r -> r.ownerId() == u.getId()).findFirst()
                            .map(Pipeline::from).orElse(Pipeline.EMPTY);
                    ActivityCounts c = counts.getOrDefault(u.getId(), ActivityCounts.ZERO);
                    return new LeaderboardRow(u.getId(), u.getName(), u.isActive(), p, c.thisWeek(), c.today(),
                            lastActive.get(u.getId()),
                            Period.of(range, period.getOrDefault(u.getId(), StatsQueries.PeriodRow.ZERO)),
                            progress.get(u.getId()));
                })
                // Ranked by revenue won in the chosen range, then by all-time revenue
                .sorted(Comparator.comparing((LeaderboardRow r) -> r.period().revenue())
                        .thenComparing(r -> r.pipeline().revenueWon()).reversed())
                .toList();
        StatsQueries.PeriodRow teamPeriod = marketing.stream()
                .map(u -> period.getOrDefault(u.getId(), StatsQueries.PeriodRow.ZERO))
                .reduce(StatsQueries.PeriodRow.ZERO, StatsQueries.PeriodRow::plus);

        ActivityCounts teamCounts = counts.values().stream().reduce(ActivityCounts.ZERO,
                (a, b) -> new ActivityCounts(a.today() + b.today(), a.thisWeek() + b.thisWeek(), a.last30Days() + b.last30Days()));
        return new TeamOverview(Pipeline.sum(rows), summary(teamCounts, queries.activityByType(null, w.monthAgo())),
                marketing.stream().filter(User::isActive).count(),
                followUps.countByDoneFalse(), followUps.countByDoneFalseAndDueAtBefore(clock.instant()),
                leaderboard, monthlyRevenue(null, 12, w), daily(null, w), Period.of(range, teamPeriod),
                series(null, range), queries.sourceReport(null, from, to),
                TargetService.sum(YearMonth.from(w.date()).toString(), progress.values()));
    }

    /**
     * Activities across the chosen range, bucketed so the chart stays readable: by day up to two
     * months, by week up to a year, by month beyond that. Empty buckets are included as zero.
     */
    private List<Point> series(Long userId, Range range) {
        long days = range.to().toEpochDay() - range.from().toEpochDay() + 1;
        String unit = days <= 62 ? "day" : days <= 366 ? "week" : "month";
        LocalDate first = switch (unit) {
            case "day" -> range.from();
            case "week" -> range.from().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            default -> range.from().withDayOfMonth(1);
        };
        Map<String, Long> counts = queries.activityBuckets(userId, startOf(range.from()), startOf(range.to().plusDays(1)), unit);
        List<Point> points = new ArrayList<>();
        for (LocalDate d = first; !d.isAfter(range.to()); ) {
            String label = switch (unit) {
                case "day" -> DAY_LABEL.format(d);
                case "week" -> "Wk " + DAY_LABEL.format(d);
                default -> MONTH_LABEL.format(d);
            };
            points.add(new Point(d.toString(), label, counts.getOrDefault(d.toString(), 0L)));
            d = switch (unit) {
                case "day" -> d.plusDays(1);
                case "week" -> d.plusWeeks(1);
                default -> d.plusMonths(1);
            };
        }
        return points;
    }

    /** Boundaries of "today", "last 7 days", "last 30 days" and "this month" in the business time zone. */
    private record Window(LocalDate date, Instant today, Instant weekAgo, Instant monthAgo, Instant monthStart) {}

    private Window window() {
        LocalDate date = LocalDate.now(clock.withZone(zone));
        return new Window(date, startOf(date), startOf(date.minusDays(6)), startOf(date.minusDays(29)),
                startOf(date.withDayOfMonth(1)));
    }

    private static ActivitySummary summary(ActivityCounts c, Map<ActivityType, Long> byType) {
        return new ActivitySummary(c.today(), c.thisWeek(), c.last30Days(), byType);
    }

    /** The last 14 days, oldest first, including days with no activity. */
    private List<Point> daily(Long userId, Window w) {
        LocalDate first = w.date().minusDays(13);
        Map<String, Long> counts = queries.activityBuckets(userId, startOf(first), startOf(w.date().plusDays(1)), "day");
        List<Point> points = new ArrayList<>();
        for (LocalDate day = first; !day.isAfter(w.date()); day = day.plusDays(1)) {
            points.add(new Point(day.toString(), DAY_LABEL.format(day), counts.getOrDefault(day.toString(), 0L)));
        }
        return points;
    }

    /** The last 8 weeks (Monday to Sunday), oldest first. */
    private List<Point> weekly(Long userId, Window w) {
        LocalDate thisWeek = w.date().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate first = thisWeek.minusWeeks(7);
        Map<String, Long> counts = queries.activityBuckets(userId, startOf(first), startOf(w.date().plusDays(1)), "week");
        List<Point> points = new ArrayList<>();
        for (LocalDate week = first; !week.isAfter(thisWeek); week = week.plusWeeks(1)) {
            points.add(new Point(week.toString(), "Wk " + DAY_LABEL.format(week), counts.getOrDefault(week.toString(), 0L)));
        }
        return points;
    }

    private List<RevenuePoint> monthlyRevenue(Long ownerId, int months, Window w) {
        YearMonth current = YearMonth.from(w.date());
        YearMonth first = current.minusMonths(months - 1);
        Map<String, RevenueRow> rows = queries.revenueByMonth(ownerId, startOf(first.atDay(1)));
        List<RevenuePoint> points = new ArrayList<>();
        for (YearMonth m = first; !m.isAfter(current); m = m.plusMonths(1)) {
            RevenueRow row = rows.get(m.toString());
            points.add(new RevenuePoint(m.toString(), MONTH_LABEL.format(m),
                    row == null ? BigDecimal.ZERO : row.revenue(), row == null ? 0 : row.conversions()));
        }
        return points;
    }

    private Instant startOf(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }
}
