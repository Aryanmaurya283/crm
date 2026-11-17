package com.crm.sales.deal;

import com.crm.identity.CurrentTenant;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.deal.DealService.DealInput;
import com.crm.sales.deal.DealService.ListFilter;
import com.crm.sales.deal.DealService.Move;
import com.crm.sales.deal.DealService.StageChangeView;
import com.crm.sales.deal.DealService.StageTotal;
import com.crm.sales.settings.StageKind;
import com.crm.shared.web.CursorPage;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Opportunities and the pipeline board. Same access rules as accounts. */
@RestController
@RequestMapping("/api/v1/deals")
public class DealController {

    private final DealService service;
    private final CurrentTenant tenant;

    public DealController(DealService service, CurrentTenant tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    /**
     * For the board, call once per column with {@code stageId}. {@code status} is OPEN, WON or
     * LOST; {@code q} matches the title anywhere.
     */
    @GetMapping
    public CursorPage<DealView> list(@AuthenticationPrincipal CurrentUser me,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(required = false) Integer stageId,
                                     @RequestParam(required = false) StageKind status,
                                     @RequestParam(required = false) Long ownerId,
                                     @RequestParam(required = false) Long accountId,
                                     @RequestParam(required = false) Long contactId,
                                     @RequestParam(defaultValue = "false") boolean deleted,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(required = false) Integer limit) {
        return service.list(me, new ListFilter(q, stageId, status, ownerId, accountId, contactId, deleted, cursor, limit));
    }

    /**
     * Count and value per stage. Won and lost columns include deals closed since {@code closedSince}
     * (default: the start of this month in the company's time zone).
     */
    @GetMapping("/board")
    public List<StageTotal> board(@AuthenticationPrincipal CurrentUser me,
                                  @RequestParam(required = false) Long ownerId,
                                  @RequestParam(required = false) Instant closedSince) {
        Instant since = closedSince != null ? closedSince
                : LocalDate.now(tenant.zone()).withDayOfMonth(1).atStartOfDay(tenant.zone()).toInstant();
        return service.board(me, ownerId, since);
    }

    @GetMapping("/{id}")
    public DealView get(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.get(me, id);
    }

    /** Every stage the deal has been through, oldest first. */
    @GetMapping("/{id}/history")
    public List<StageChangeView> history(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.history(me, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DealView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody DealInput in) {
        return service.create(me, in);
    }

    @PutMapping("/{id}")
    public DealView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody DealInput in) {
        return service.update(me, id, in);
    }

    @PostMapping("/{id}/stage")
    public DealView move(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody Move req) {
        return service.move(me, id, req);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        service.delete(me, id);
    }

    @PostMapping("/{id}/restore")
    public DealView restore(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.restore(me, id);
    }
}
