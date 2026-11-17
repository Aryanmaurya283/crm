package com.crm.sales.account;

import com.crm.identity.security.CurrentUser;
import com.crm.sales.account.AccountService.AccountInput;
import com.crm.sales.account.AccountService.ListFilter;
import com.crm.shared.web.CursorPage;
import jakarta.validation.Valid;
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

/** Companies. Everyone works within their access scope: admin all, manager their team, rep their own. */
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService service;

    public AccountController(AccountService service) {
        this.service = service;
    }

    /**
     * Most recently changed first. {@code q} matches name or domain anywhere; {@code client=true}
     * lists only accounts with a won deal; {@code deleted=true} lists the recycle bin.
     */
    @GetMapping
    public CursorPage<AccountView> list(@AuthenticationPrincipal CurrentUser me,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(required = false) Long ownerId,
                                        @RequestParam(required = false) Boolean client,
                                        @RequestParam(defaultValue = "false") boolean deleted,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(required = false) Integer limit) {
        return service.list(me, new ListFilter(q, ownerId, client, deleted, cursor, limit));
    }

    @GetMapping("/{id}")
    public AccountView get(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.get(me, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody AccountInput in) {
        return service.create(me, in);
    }

    @PutMapping("/{id}")
    public AccountView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody AccountInput in) {
        return service.update(me, id, in);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        service.delete(me, id);
    }

    @PostMapping("/{id}/restore")
    public AccountView restore(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.restore(me, id);
    }
}
