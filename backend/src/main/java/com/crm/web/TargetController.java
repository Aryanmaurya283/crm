package com.crm.web;

import com.crm.dto.Requests;
import com.crm.service.TargetService;
import jakarta.validation.Valid;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import org.springframework.web.bind.annotation.*;

/** Admin-only (see SecurityConfig): set and review monthly targets. */
@RestController
@RequestMapping("/api/admin/targets")
public class TargetController {

    private final TargetService targets;
    private final ZoneId zone;

    public TargetController(TargetService targets, ZoneId businessZone) {
        this.targets = targets;
        this.zone = businessZone;
    }

    /** {@code month} as yyyy-MM; defaults to the current month. */
    @GetMapping
    public List<TargetService.TargetRow> list(@RequestParam(required = false) String month) {
        return targets.list(month == null ? YearMonth.now(zone) : TargetService.parseMonth(month));
    }

    @PutMapping("/{userId}")
    public TargetService.TargetRow save(@PathVariable Long userId, @Valid @RequestBody Requests.SaveTarget req) {
        return targets.save(userId, req);
    }
}
