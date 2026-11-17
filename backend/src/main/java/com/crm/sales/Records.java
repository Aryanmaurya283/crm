package com.crm.sales;

import com.crm.identity.AccessScope;
import com.crm.sales.account.Account;
import com.crm.sales.account.AccountRepository;
import com.crm.sales.contact.Contact;
import com.crm.sales.contact.ContactRepository;
import com.crm.sales.deal.Deal;
import com.crm.sales.deal.DealRepository;
import com.crm.shared.web.ApiException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Finds accounts, contacts and deals the caller is allowed to see, and checks links between them.
 * The one place visibility of sales records is decided, used by this module and by the activity
 * module (activities and follow-ups attach to these records).
 *
 * <p>A record outside the caller's scope is reported exactly like one that does not exist, so its
 * existence is not revealed.
 */
@Component
public class Records {

    private final AccountRepository accounts;
    private final ContactRepository contacts;
    private final DealRepository deals;

    public Records(AccountRepository accounts, ContactRepository contacts, DealRepository deals) {
        this.accounts = accounts;
        this.contacts = contacts;
        this.deals = deals;
    }

    /** What an activity or follow-up is about, after filling in implied links. */
    public record Links(Long accountId, Long contactId, Long dealId) {
        public boolean isEmpty() {
            return accountId == null && contactId == null && dealId == null;
        }
    }

    public Account account(AccessScope scope, long id) {
        return visible(accounts.findById(id), scope).orElseThrow(() -> ApiException.notFound("Account"));
    }

    public Contact contact(AccessScope scope, long id) {
        return visible(contacts.findById(id), scope).orElseThrow(() -> ApiException.notFound("Contact"));
    }

    public Deal deal(AccessScope scope, long id) {
        return visible(deals.findById(id), scope).orElseThrow(() -> ApiException.notFound("Deal"));
    }

    /** Including soft-deleted ones, for restore. */
    public <T extends SalesRecord> T includingDeleted(AccessScope scope, Optional<T> record, String what) {
        return record.filter(r -> scope.includes(r.getOwnerId())).orElseThrow(() -> ApiException.notFound(what));
    }

    /** A live, visible account to link something to. */
    public Account linkableAccount(AccessScope scope, long id) {
        return visible(accounts.findById(id), scope)
                .orElseThrow(() -> ApiException.badRequest("INVALID_LINK", "That account does not exist or you cannot see it."));
    }

    public Contact linkableContact(AccessScope scope, long id) {
        return visible(contacts.findById(id), scope)
                .orElseThrow(() -> ApiException.badRequest("INVALID_LINK", "That contact does not exist or you cannot see it."));
    }

    public Deal linkableDeal(AccessScope scope, long id) {
        return visible(deals.findById(id), scope)
                .orElseThrow(() -> ApiException.badRequest("INVALID_LINK", "That deal does not exist or you cannot see it."));
    }

    /**
     * Validates the records an activity or follow-up is attached to and fills in the implied ones:
     * a deal implies its account and contact, a contact implies its company. That way an account's
     * timeline also shows the calls logged against its deals and people. An explicitly given
     * account that contradicts the deal or contact is rejected.
     */
    public Links resolve(AccessScope scope, Long accountId, Long contactId, Long dealId) {
        Long account = accountId;
        Long contact = contactId;
        if (dealId != null) {
            Deal deal = linkableDeal(scope, dealId);
            account = merge(account, deal.getAccountId(), "The deal belongs to a different account.");
            contact = contact != null ? contact : deal.getContactId();
        }
        if (contactId != null) {
            Contact c = linkableContact(scope, contactId);
            if (accountId != null) {
                merge(accountId, c.getAccountId(), "The contact works at a different account.");
            }
            account = account != null ? account : c.getAccountId();
        }
        if (accountId != null) {
            linkableAccount(scope, accountId);
        }
        return new Links(account, contact, dealId);
    }

    /** Whether the caller can see at least one of the records something is attached to. */
    public boolean anyVisible(AccessScope scope, Long accountId, Long contactId, Long dealId) {
        return (accountId != null && accounts.findById(accountId).filter(r -> scope.includes(r.getOwnerId())).isPresent())
                || (contactId != null && contacts.findById(contactId).filter(r -> scope.includes(r.getOwnerId())).isPresent())
                || (dealId != null && deals.findById(dealId).filter(r -> scope.includes(r.getOwnerId())).isPresent());
    }

    /** Names for display in lists, fetched in one query per kind instead of one per row. */
    public Map<Long, String> accountNames(Collection<Long> ids) {
        Map<Long, String> names = new HashMap<>();
        accounts.findAllById(ids.stream().filter(Objects::nonNull).distinct().toList())
                .forEach(a -> names.put(a.getId(), a.getName()));
        return names;
    }

    public Map<Long, String> contactNames(Collection<Long> ids) {
        Map<Long, String> names = new HashMap<>();
        contacts.findAllById(ids.stream().filter(Objects::nonNull).distinct().toList())
                .forEach(c -> names.put(c.getId(), c.fullName()));
        return names;
    }

    public Map<Long, String> dealTitles(Collection<Long> ids) {
        Map<Long, String> titles = new HashMap<>();
        deals.findAllById(ids.stream().filter(Objects::nonNull).distinct().toList())
                .forEach(d -> titles.put(d.getId(), d.getTitle()));
        return titles;
    }

    private static <T extends SalesRecord> Optional<T> visible(Optional<T> record, AccessScope scope) {
        return record.filter(r -> !r.isDeleted() && scope.includes(r.getOwnerId()));
    }

    private static Long merge(Long given, Long implied, String mismatch) {
        if (given != null && implied != null && !given.equals(implied)) {
            throw ApiException.badRequest("LINK_MISMATCH", mismatch);
        }
        return given != null ? given : implied;
    }
}
