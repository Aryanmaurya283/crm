package com.crm.service;

import com.crm.domain.ActivityType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Read-only reporting queries. CRUD goes through JPA entities; dashboards use plain SQL so PostgreSQL
 * does the counting and summing (GROUP BY, FILTER, date_trunc) and only small result sets come back,
 * however many clients and activities there are.
 *
 * <p>A {@code null} userId means "the whole team".
 */
@Component
public class StatsQueries {

    /** Per-owner pipeline totals. */
    public record PipelineRow(long ownerId, long leads, long prospects, long clients, BigDecimal pipelineValue,
                              BigDecimal revenueWon, BigDecimal revenueThisMonth) {}

    public record ActivityCounts(long today, long thisWeek, long last30Days) {
        static final ActivityCounts ZERO = new ActivityCounts(0, 0, 0);
    }

    public record RevenueRow(String month, BigDecimal revenue, long conversions) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final ZoneId zone;

    public StatsQueries(NamedParameterJdbcTemplate jdbc, ZoneId businessZone) {
        this.jdbc = jdbc;
        this.zone = businessZone;
    }

    public List<PipelineRow> pipelineByOwner(Long ownerId, Instant monthStart) {
        String sql = """
                SELECT owner_id,
                       count(*) FILTER (WHERE stage = 'LEAD')                                   AS leads,
                       count(*) FILTER (WHERE stage = 'PROSPECT')                               AS prospects,
                       count(*) FILTER (WHERE stage = 'CLIENT')                                 AS clients,
                       coalesce(sum(expected_value) FILTER (WHERE stage <> 'CLIENT'), 0)        AS pipeline_value,
                       coalesce(sum(closed_value)   FILTER (WHERE stage = 'CLIENT'), 0)         AS revenue_won,
                       coalesce(sum(closed_value)   FILTER (WHERE stage = 'CLIENT'
                                                             AND converted_at >= :monthStart), 0) AS revenue_this_month
                FROM clients
                WHERE CAST(:ownerId AS BIGINT) IS NULL OR owner_id = :ownerId
                GROUP BY owner_id
                """;
        return jdbc.query(sql, params(ownerId).addValue("monthStart", ts(monthStart)), (rs, i) -> new PipelineRow(
                rs.getLong("owner_id"), rs.getLong("leads"), rs.getLong("prospects"), rs.getLong("clients"),
                rs.getBigDecimal("pipeline_value"), rs.getBigDecimal("revenue_won"), rs.getBigDecimal("revenue_this_month")));
    }

    /** Activity counts per user since the start of today, of the 7-day window and of the 30-day window. */
    public Map<Long, ActivityCounts> activityCountsByUser(Long userId, Instant today, Instant week, Instant month) {
        String sql = """
                SELECT user_id,
                       count(*) FILTER (WHERE occurred_at >= :today) AS today,
                       count(*) FILTER (WHERE occurred_at >= :week)  AS this_week,
                       count(*)                                     AS last_30_days
                FROM activities
                WHERE occurred_at >= :month AND (CAST(:userId AS BIGINT) IS NULL OR user_id = :userId)
                GROUP BY user_id
                """;
        MapSqlParameterSource p = params(userId).addValue("today", ts(today)).addValue("week", ts(week)).addValue("month", ts(month));
        Map<Long, ActivityCounts> result = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            result.put(rs.getLong("user_id"),
                    new ActivityCounts(rs.getLong("today"), rs.getLong("this_week"), rs.getLong("last_30_days")));
        });
        return result;
    }

    public Map<ActivityType, Long> activityByType(Long userId, Instant since) {
        String sql = """
                SELECT type, count(*) AS n FROM activities
                WHERE occurred_at >= :since AND (CAST(:userId AS BIGINT) IS NULL OR user_id = :userId)
                GROUP BY type
                """;
        Map<ActivityType, Long> result = new EnumMap<>(ActivityType.class);
        for (ActivityType t : ActivityType.values()) {
            result.put(t, 0L);
        }
        jdbc.query(sql, params(userId).addValue("since", ts(since)),
                rs -> { result.put(ActivityType.valueOf(rs.getString("type")), rs.getLong("n")); });
        return result;
    }

    /**
     * Activity count per local day, ISO week (starting Monday) or month in [from, to), keyed by the
     * bucket's start date as yyyy-MM-dd in the business time zone.
     */
    public Map<String, Long> activityBuckets(Long userId, Instant from, Instant to, String unit) {
        if (!List.of("day", "week", "month").contains(unit)) {
            throw new IllegalArgumentException(unit);   // never user input, but keep the SQL fragment closed
        }
        String sql = """
                SELECT to_char(date_trunc('%s', occurred_at AT TIME ZONE :tz), 'YYYY-MM-DD') AS bucket, count(*) AS n
                FROM activities
                WHERE occurred_at >= :from AND occurred_at < :to AND (CAST(:userId AS BIGINT) IS NULL OR user_id = :userId)
                GROUP BY bucket
                """.formatted(unit);
        Map<String, Long> result = new HashMap<>();
        jdbc.query(sql, params(userId).addValue("from", ts(from)).addValue("to", ts(to)).addValue("tz", zone.getId()),
                rs -> { result.put(rs.getString("bucket"), rs.getLong("n")); });
        return result;
    }

    /** What each person did in [from, to): leads added, deals won, revenue won, activities logged. */
    public record PeriodRow(long newClients, long conversions, BigDecimal revenue, long activities) {
        static final PeriodRow ZERO = new PeriodRow(0, 0, BigDecimal.ZERO, 0);

        PeriodRow plus(PeriodRow o) {
            return new PeriodRow(newClients + o.newClients, conversions + o.conversions, revenue.add(o.revenue),
                    activities + o.activities);
        }
    }

    /**
     * Revenue and conversions are credited to the client's current owner. Keyed by user id; people with
     * nothing in the period are absent.
     */
    public Map<Long, PeriodRow> periodByUser(Long userId, Instant from, Instant to) {
        MapSqlParameterSource p = params(userId).addValue("from", ts(from)).addValue("to", ts(to));
        Map<Long, PeriodRow> result = new HashMap<>();
        jdbc.query("""
                SELECT owner_id,
                       count(*) FILTER (WHERE created_at >= :from AND created_at < :to)                          AS new_clients,
                       count(*) FILTER (WHERE stage = 'CLIENT' AND converted_at >= :from AND converted_at < :to) AS conversions,
                       coalesce(sum(closed_value) FILTER (WHERE stage = 'CLIENT'
                                                          AND converted_at >= :from AND converted_at < :to), 0) AS revenue
                FROM clients
                WHERE (CAST(:ownerId AS BIGINT) IS NULL OR owner_id = :ownerId)
                  AND ((created_at >= :from AND created_at < :to) OR (converted_at >= :from AND converted_at < :to))
                GROUP BY owner_id
                """, p, rs -> {
            result.put(rs.getLong("owner_id"), new PeriodRow(rs.getLong("new_clients"), rs.getLong("conversions"),
                    rs.getBigDecimal("revenue"), 0));
        });
        jdbc.query("""
                SELECT user_id, count(*) AS n FROM activities
                WHERE occurred_at >= :from AND occurred_at < :to AND (CAST(:userId AS BIGINT) IS NULL OR user_id = :userId)
                GROUP BY user_id
                """, p, rs -> {
            result.merge(rs.getLong("user_id"), new PeriodRow(0, 0, BigDecimal.ZERO, rs.getLong("n")), PeriodRow::plus);
        });
        return result;
    }

    public record SourceRow(String source, long leads, long won, double conversionRate, BigDecimal revenue,
                            BigDecimal openValue) {}

    /**
     * Cohort view of lead quality: of the clients <em>added</em> in [from, to), how many came from each
     * source, how many have been won so far, and what they are worth.
     */
    public List<SourceRow> sourceReport(Long ownerId, Instant from, Instant to) {
        return jdbc.query("""
                SELECT source,
                       count(*)                                                          AS leads,
                       count(*) FILTER (WHERE stage = 'CLIENT')                          AS won,
                       coalesce(sum(closed_value) FILTER (WHERE stage = 'CLIENT'), 0)    AS revenue,
                       coalesce(sum(expected_value) FILTER (WHERE stage <> 'CLIENT'), 0) AS open_value
                FROM clients
                WHERE created_at >= :from AND created_at < :to
                  AND (CAST(:ownerId AS BIGINT) IS NULL OR owner_id = :ownerId)
                GROUP BY source
                ORDER BY revenue DESC, leads DESC
                """, params(ownerId).addValue("from", ts(from)).addValue("to", ts(to)), (rs, i) -> {
            long leads = rs.getLong("leads");
            long won = rs.getLong("won");
            double rate = leads == 0 ? 0 : Math.round(won * 1000.0 / leads) / 10.0;
            return new SourceRow(rs.getString("source"), leads, won, rate, rs.getBigDecimal("revenue"),
                    rs.getBigDecimal("open_value"));
        });
    }

    /** Revenue won and number of conversions per month (yyyy-MM) in the business time zone. */
    public Map<String, RevenueRow> revenueByMonth(Long ownerId, Instant since) {
        String sql = """
                SELECT to_char(date_trunc('month', converted_at AT TIME ZONE :tz), 'YYYY-MM') AS month,
                       coalesce(sum(closed_value), 0) AS revenue, count(*) AS conversions
                FROM clients
                WHERE stage = 'CLIENT' AND converted_at >= :since
                  AND (CAST(:ownerId AS BIGINT) IS NULL OR owner_id = :ownerId)
                GROUP BY month
                """;
        MapSqlParameterSource p = new MapSqlParameterSource("ownerId", ownerId)
                .addValue("since", ts(since)).addValue("tz", zone.getId());
        Map<String, RevenueRow> result = new HashMap<>();
        jdbc.query(sql, p, rs -> {
            String month = rs.getString("month");
            result.put(month, new RevenueRow(month, rs.getBigDecimal("revenue"), rs.getLong("conversions")));
        });
        return result;
    }

    /** Most recent event per user: what the admin sees as "last active". */
    public Map<Long, Instant> lastActiveByUser(Long userId) {
        String sql = """
                SELECT actor_id, max(created_at) AS last_at FROM events
                WHERE CAST(:userId AS BIGINT) IS NULL OR actor_id = :userId
                GROUP BY actor_id
                """;
        Map<Long, Instant> result = new HashMap<>();
        jdbc.query(sql, params(userId), rs -> {
            result.put(rs.getLong("actor_id"), rs.getTimestamp("last_at").toInstant());
        });
        return result;
    }

    private static MapSqlParameterSource params(Long userId) {
        return new MapSqlParameterSource("userId", userId).addValue("ownerId", userId);
    }

    /** Bound as timestamptz, independent of the JVM's default time zone. */
    private static OffsetDateTime ts(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
