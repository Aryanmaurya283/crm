package com.crm.reporting;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
import com.crm.identity.Permission;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Monthly targets per person: revenue to win and number of deals to win. Managers set them for
 * their team, admins for anyone; nobody but an admin sets their own.
 */
@RestController
@RequestMapping("/api/v1/targets")
public class TargetController {

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final AccessScopes scopes;
    private final CurrentTenant tenant;
    private final EventLog events;

    public TargetController(JdbcTemplate jdbc, UserRepository users, AccessScopes scopes, CurrentTenant tenant,
                            EventLog events) {
        this.jdbc = jdbc;
        this.users = users;
        this.scopes = scopes;
        this.tenant = tenant;
        this.events = events;
    }

    public record TargetInput(@NotNull @PositiveOrZero Long revenueMinor, @NotNull @PositiveOrZero Integer dealsWon) {}

    public record TargetView(long userId, String name, String month, Long revenueMinor, Integer dealsWon) {}

    /** Everyone in the caller's scope, with their target for the month ({@code null} if none is set). */
    @GetMapping
    @Transactional(readOnly = true)
    public List<TargetView> list(@AuthenticationPrincipal CurrentUser me, @RequestParam(required = false) YearMonth month) {
        YearMonth m = month != null ? month : YearMonth.now(tenant.zone());
        AccessScope scope = scopes.of(me);
        Map<Long, long[]> targets = new HashMap<>();
        jdbc.query("SELECT user_id, revenue_minor, deals_won FROM monthly_targets WHERE tenant_id = ? AND month = ?",
                rs -> {
                    targets.put(rs.getLong(1), new long[] {rs.getLong(2), rs.getInt(3)});
                }, me.tenantId(), Date.valueOf(m.atDay(1)));
        return users.findAllByOrderByNameAsc().stream()
                .filter(u -> u.isActive() && scope.includes(u.getId()))
                .map(u -> {
                    long[] t = targets.get(u.getId());
                    return new TargetView(u.getId(), u.getName(), m.toString(), t == null ? null : t[0],
                            t == null ? null : (int) t[1]);
                }).toList();
    }

    @PutMapping("/{userId}")
    @Transactional
    @PreAuthorize("hasAuthority('MANAGE_TARGETS')")
    public TargetView set(@AuthenticationPrincipal CurrentUser me, @PathVariable long userId,
                          @RequestParam YearMonth month, @Valid @RequestBody TargetInput in) {
        AccessScope scope = scopes.of(me);
        User user = users.findById(userId).filter(u -> scope.includes(u.getId()))
                .orElseThrow(() -> ApiException.notFound("User"));
        if (userId == me.id() && !me.can(Permission.VIEW_ALL_RECORDS)) {
            throw ApiException.forbidden("Your own target is set by an admin.");
        }
        LocalDate first = month.atDay(1);
        jdbc.update("""
                INSERT INTO monthly_targets (tenant_id, user_id, month, revenue_minor, deals_won) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id, month) DO UPDATE SET revenue_minor = EXCLUDED.revenue_minor, deals_won = EXCLUDED.deals_won
                """, me.tenantId(), userId, Date.valueOf(first), in.revenueMinor(), in.dealsWon());
        events.record(EventType.TARGET_SET, EntityType.TARGET, userId, me.id(), Map.of(
                "userId", userId, "month", month.toString(), "revenueMinor", in.revenueMinor(), "dealsWon", in.dealsWon()));
        return new TargetView(userId, user.getName(), month.toString(), in.revenueMinor(), in.dealsWon());
    }
}
