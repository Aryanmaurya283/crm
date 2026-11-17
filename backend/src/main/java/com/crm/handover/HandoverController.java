package com.crm.handover;

import com.crm.activity.TaskRepository;
import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.SalesRecord;
import com.crm.sales.account.AccountRepository;
import com.crm.sales.contact.ContactRepository;
import com.crm.sales.deal.DealRepository;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * When a rep leaves or changes territory, moves everything they are working on to a colleague in
 * one transaction: accounts, contacts, open deals and open follow-ups. Won and lost deals stay
 * with the person who closed them, so past results are still credited correctly.
 *
 * <p>Lives in its own package because it spans the sales and activity modules, which do not
 * depend on each other in that direction.
 */
@RestController
@RequestMapping("/api/v1/handovers")
public class HandoverController {

    private final UserRepository users;
    private final AccessScopes scopes;
    private final AccountRepository accounts;
    private final ContactRepository contacts;
    private final DealRepository deals;
    private final TaskRepository tasks;
    private final EventLog events;

    public HandoverController(UserRepository users, AccessScopes scopes, AccountRepository accounts,
                              ContactRepository contacts, DealRepository deals, TaskRepository tasks, EventLog events) {
        this.users = users;
        this.scopes = scopes;
        this.accounts = accounts;
        this.contacts = contacts;
        this.deals = deals;
        this.tasks = tasks;
        this.events = events;
    }

    public record HandoverRequest(@NotNull Long fromUserId, @NotNull Long toUserId) {}

    public record HandoverResult(int accounts, int contacts, int openDeals, int openTasks) {}

    @PostMapping
    @Transactional
    @PreAuthorize("hasAuthority('REASSIGN_RECORDS')")
    public HandoverResult handOver(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody HandoverRequest req) {
        if (req.fromUserId().equals(req.toUserId())) {
            throw ApiException.badRequest("SAME_USER", "Choose a different person to hand the records to.");
        }
        AccessScope scope = scopes.of(me);
        User from = users.findById(req.fromUserId()).filter(u -> scope.includes(u.getId()))
                .orElseThrow(() -> ApiException.notFound("User"));
        User to = users.findById(req.toUserId()).filter(u -> scope.includes(u.getId()))
                .orElseThrow(() -> ApiException.badRequest("INVALID_OWNER", "That user does not exist or is not in your team."));
        if (!to.isActive()) {
            throw ApiException.badRequest("INVALID_OWNER", "Records cannot be handed to a deactivated user.");
        }
        Instant now = SalesRecord.now();
        HandoverResult result = new HandoverResult(
                accounts.reassignAll(from.getId(), to.getId(), now),
                contacts.reassignAll(from.getId(), to.getId(), now),
                deals.reassignOpen(from.getId(), to.getId(), now),
                tasks.reassignOpen(from.getId(), to.getId(), now));
        events.record(EventType.RECORDS_HANDED_OVER, EntityType.USER, from.getId(), me.id(), Map.of(
                "to", to.getId(), "accounts", result.accounts(), "contacts", result.contacts(),
                "openDeals", result.openDeals(), "openTasks", result.openTasks()));
        return result;
    }
}
