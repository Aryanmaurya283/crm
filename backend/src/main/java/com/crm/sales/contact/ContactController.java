package com.crm.sales.contact;

import com.crm.identity.security.CurrentUser;
import com.crm.sales.contact.ContactService.ContactInput;
import com.crm.sales.contact.ContactService.ListFilter;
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

/** People. Same access rules as accounts. */
@RestController
@RequestMapping("/api/v1/contacts")
public class ContactController {

    private final ContactService service;

    public ContactController(ContactService service) {
        this.service = service;
    }

    /** {@code q} matches the name anywhere or the exact email; {@code phone} matches however the number is written. */
    @GetMapping
    public CursorPage<ContactView> list(@AuthenticationPrincipal CurrentUser me,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(required = false) String phone,
                                        @RequestParam(required = false) Long accountId,
                                        @RequestParam(required = false) Long ownerId,
                                        @RequestParam(defaultValue = "false") boolean deleted,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(required = false) Integer limit) {
        return service.list(me, new ListFilter(q, phone, accountId, ownerId, deleted, cursor, limit));
    }

    @GetMapping("/{id}")
    public ContactView get(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.get(me, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ContactView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody ContactInput in) {
        return service.create(me, in);
    }

    @PutMapping("/{id}")
    public ContactView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody ContactInput in) {
        return service.update(me, id, in);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        service.delete(me, id);
    }

    @PostMapping("/{id}/restore")
    public ContactView restore(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.restore(me, id);
    }
}
