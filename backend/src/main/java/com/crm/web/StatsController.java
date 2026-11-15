package com.crm.web;

import com.crm.security.CurrentUser;
import com.crm.service.StatsService;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * Dashboards. {@code from} and {@code to} (yyyy-MM-dd, both inclusive) choose the reporting period;
 * without them the period is this month so far.
 */
@RestController
@RequestMapping("/api")
public class StatsController {

    private final StatsService stats;

    public StatsController(StatsService stats) {
        this.stats = stats;
    }

    @GetMapping("/stats/me")
    public StatsService.PersonStats mine(@AuthenticationPrincipal CurrentUser me,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return stats.person(me.id(), range(from, to));
    }

    /** Admin-only (see SecurityConfig). */
    @GetMapping("/admin/team")
    public StatsService.TeamOverview team(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return stats.team(range(from, to));
    }

    /** Admin-only (see SecurityConfig). */
    @GetMapping("/admin/users/{id}/stats")
    public StatsService.PersonStats person(@PathVariable Long id,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return stats.person(id, range(from, to));
    }

    private StatsService.Range range(LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            return stats.defaultRange();
        }
        if (from == null || to == null) {
            throw ApiException.badRequest("Provide both from and to, or neither");
        }
        return new StatsService.Range(from, to);
    }
}
