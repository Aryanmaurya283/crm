package com.crm.service;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.crm.dto.Requests;
import com.crm.repo.UserRepository;
import com.crm.service.StatsQueries.PeriodRow;
import com.crm.web.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Monthly revenue and conversion targets per marketing person, and progress against them. */
@Service
public class TargetService {

    /** Target and what has been achieved so far in that month. Targets of 0 mean "not set". */
    public record TargetProgress(String month, BigDecimal revenueTarget, BigDecimal revenueAchieved,
                                 int conversionsTarget, long conversionsAchieved) {}

    public record TargetRow(Long userId, String name, boolean active, TargetProgress progress) {}

    private record Target(BigDecimal revenue, int conversions) {
        static final Target NONE = new Target(BigDecimal.ZERO, 0);
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final UserRepository users;
    private final StatsQueries queries;
    private final ZoneId zone;

    public TargetService(NamedParameterJdbcTemplate jdbc, UserRepository users, StatsQueries queries, ZoneId businessZone) {
        this.jdbc = jdbc;
        this.users = users;
        this.queries = queries;
        this.zone = businessZone;
    }

    public static YearMonth parseMonth(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("Month must look like 2026-11");
        }
    }

    @Transactional(readOnly = true)
    public List<TargetRow> list(YearMonth month) {
        Map<Long, TargetProgress> progress = progressByUser(month);
        return users.findByRoleOrderByName(Role.MARKETING).stream()
                .map(u -> new TargetRow(u.getId(), u.getName(), u.isActive(), progress.get(u.getId())))
                .toList();
    }

    @Transactional
    public TargetRow save(Long userId, Requests.SaveTarget req) {
        User user = users.findById(userId).filter(u -> u.getRole() == Role.MARKETING)
                .orElseThrow(() -> ApiException.notFound("Marketing person"));
        YearMonth month = parseMonth(req.month());
        jdbc.update("""
                INSERT INTO monthly_targets (user_id, month, revenue_target, conversions_target)
                VALUES (:userId, :month, :revenue, :conversions)
                ON CONFLICT (user_id, month)
                DO UPDATE SET revenue_target = EXCLUDED.revenue_target, conversions_target = EXCLUDED.conversions_target
                """, new MapSqlParameterSource("userId", userId).addValue("month", month.atDay(1))
                .addValue("revenue", req.revenueTarget()).addValue("conversions", req.conversionsTarget()));
        return new TargetRow(user.getId(), user.getName(), user.isActive(), progressByUser(month).get(userId));
    }

    /** Progress for every marketing person in the given month (entries exist even with no target set). */
    @Transactional(readOnly = true)
    public Map<Long, TargetProgress> progressByUser(YearMonth month) {
        Map<Long, Target> targets = new HashMap<>();
        jdbc.query("SELECT user_id, revenue_target, conversions_target FROM monthly_targets WHERE month = :month",
                new MapSqlParameterSource("month", month.atDay(1)),
                rs -> { targets.put(rs.getLong("user_id"), new Target(rs.getBigDecimal("revenue_target"), rs.getInt("conversions_target"))); });

        Map<Long, PeriodRow> achieved = queries.periodByUser(null, start(month.atDay(1)), start(month.plusMonths(1).atDay(1)));
        Map<Long, TargetProgress> result = new HashMap<>();
        for (User u : users.findByRoleOrderByName(Role.MARKETING)) {
            Target t = targets.getOrDefault(u.getId(), Target.NONE);
            PeriodRow a = achieved.getOrDefault(u.getId(), PeriodRow.ZERO);
            result.put(u.getId(), new TargetProgress(month.toString(), t.revenue(), a.revenue(), t.conversions(), a.conversions()));
        }
        return result;
    }

    /** The whole team's targets and achievements added together. */
    static TargetProgress sum(String month, Iterable<TargetProgress> all) {
        BigDecimal revenueTarget = BigDecimal.ZERO;
        BigDecimal revenue = BigDecimal.ZERO;
        int conversionsTarget = 0;
        long conversions = 0;
        for (TargetProgress p : all) {
            revenueTarget = revenueTarget.add(p.revenueTarget());
            revenue = revenue.add(p.revenueAchieved());
            conversionsTarget += p.conversionsTarget();
            conversions += p.conversionsAchieved();
        }
        return new TargetProgress(month, revenueTarget, revenue, conversionsTarget, conversions);
    }

    private Instant start(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }
}
