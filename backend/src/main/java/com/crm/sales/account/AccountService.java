package com.crm.sales.account;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.Normalize;
import com.crm.sales.Ownership;
import com.crm.sales.RecordLifecycle;
import com.crm.sales.Records;
import com.crm.sales.settings.Lookups;
import com.crm.shared.Text;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.persistence.JpqlQuery;
import com.crm.shared.web.ApiException;
import com.crm.shared.web.CursorPage;
import com.crm.shared.web.CursorPage.Cursor;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class AccountService {

    private final AccountRepository accounts;
    private final Records records;
    private final AccessScopes scopes;
    private final Ownership ownership;
    private final Lookups lookups;
    private final EventLog events;
    private final ApplicationEventPublisher publisher;
    private final EntityManager em;

    public AccountService(AccountRepository accounts, Records records, AccessScopes scopes, Ownership ownership,
                          Lookups lookups, EventLog events, ApplicationEventPublisher publisher, EntityManager em) {
        this.accounts = accounts;
        this.records = records;
        this.scopes = scopes;
        this.ownership = ownership;
        this.lookups = lookups;
        this.events = events;
        this.publisher = publisher;
        this.em = em;
    }

    /**
     * The editable fields. On update, {@code version} must match the copy the client edited, and
     * the whole record is replaced (an omitted field is cleared).
     */
    public record AccountInput(Integer version,
                               @NotBlank @Size(max = 200) String name,
                               @Size(max = 300) String domain,
                               @Size(max = 80) String industry,
                               @Size(max = 32) String phone,
                               @Size(max = 300) String website,
                               @Size(max = 100) String city,
                               @Pattern(regexp = "^[A-Za-z]{2}$", message = "must be a 2-letter country code") String country,
                               Integer sourceId,
                               Long ownerId,
                               @Size(max = 20000) String notes) {}

    public record ListFilter(String q, Long ownerId, Boolean client, boolean deleted, String cursor, Integer limit) {}

    @Transactional(readOnly = true)
    public CursorPage<AccountView> list(CurrentUser me, ListFilter f) {
        AccessScope scope = scopes.of(me);
        int size = CursorPage.size(f.limit());
        JpqlQuery query = new JpqlQuery("select a from Account a")
                .where(f.deleted() ? "a.deletedAt is not null" : "a.deletedAt is null")
                .whereIfPresent(f.ownerId(), "a.ownerId = :ownerId", "ownerId");
        if (!scope.all()) {
            query.where("a.ownerId in :scope", "scope", scope.userIds());
        }
        if (Text.clean(f.q()) != null) {
            query.where("(lower(a.name) like :q escape '!' or lower(a.domain) like :q escape '!')", "q", JpqlQuery.contains(f.q()));
        }
        if (f.client() != null) {
            query.where(f.client() ? "a.customerSince is not null" : "a.customerSince is null");
        }
        Cursor after = Cursor.decode(f.cursor());
        if (after != null) {
            query.where("(a.updatedAt < :at or (a.updatedAt = :at and a.id < :id))", "at", after.at()).param("id", after.id());
        }
        return CursorPage.of(query.fetch(em, Account.class, "a.updatedAt desc, a.id desc", size + 1), size,
                a -> new Cursor(a.getUpdatedAt(), a.getId()), AccountView::of);
    }

    @Transactional(readOnly = true)
    public AccountView get(CurrentUser me, long id) {
        return AccountView.of(records.account(scopes.of(me), id));
    }

    public AccountView create(CurrentUser me, AccountInput in) {
        AccessScope scope = scopes.of(me);
        long owner = ownership.resolve(me, scope, in.ownerId(), null);
        String domain = Normalize.domain(in.domain() != null ? in.domain() : in.website());
        checkDomain(scope, domain, null);
        lookups.checkSource(null, in.sourceId());

        Account account = new Account(in.name().trim(), owner, me.id());
        apply(account, in, domain, new Changes());
        accounts.saveAndFlush(account);
        events.record(EventType.ACCOUNT_CREATED, EntityType.ACCOUNT, account.getId(), me.id(),
                Map.of("name", account.getName(), "ownerId", owner));
        return AccountView.of(account);
    }

    public AccountView update(CurrentUser me, long id, AccountInput in) {
        AccessScope scope = scopes.of(me);
        Account account = records.account(scope, id);
        account.checkVersion(in.version());
        long owner = ownership.resolve(me, scope, in.ownerId(), account.getOwnerId());
        String domain = Normalize.domain(in.domain() != null ? in.domain() : in.website());
        checkDomain(scope, domain, id);
        lookups.checkSource(account.getSourceId(), in.sourceId());

        Changes changes = new Changes();
        account.setName(changes.track("name", account.getName(), in.name().trim()));
        apply(account, in, domain, changes);
        long previousOwner = account.getOwnerId();
        account.setOwnerId(changes.track("ownerId", previousOwner, owner));
        if (changes.isEmpty()) {
            return AccountView.of(account);
        }
        accounts.flush();
        events.record(EventType.ACCOUNT_UPDATED, EntityType.ACCOUNT, id, me.id(), changes.asPayload());
        if (previousOwner != owner) {
            events.record(EventType.ACCOUNT_REASSIGNED, EntityType.ACCOUNT, id, me.id(), Map.of("from", previousOwner, "to", owner));
        }
        return AccountView.of(account);
    }

    /**
     * Soft delete. Refused while the account has open deals: they would vanish from the pipeline
     * with it. Its open follow-ups are cancelled with it (and come back on restore).
     */
    public void delete(CurrentUser me, long id) {
        Account account = records.account(scopes.of(me), id);
        if (accounts.openDeals(id) > 0) {
            throw ApiException.conflict("HAS_OPEN_DEALS", "Close or move this account's open deals before deleting it.");
        }
        account.delete();
        accounts.flush();
        events.record(EventType.ACCOUNT_DELETED, EntityType.ACCOUNT, id, me.id(), Map.of("name", account.getName()));
        publisher.publishEvent(new RecordLifecycle.Deleted(EntityType.ACCOUNT, id, account.getDeletedAt()));
    }

    public AccountView restore(CurrentUser me, long id) {
        AccessScope scope = scopes.of(me);
        Account account = records.includingDeleted(scope, accounts.findById(id), "Account");
        if (!account.isDeleted()) {
            return AccountView.of(account);
        }
        if (account.getDomain() != null && accounts.findLiveByDomain(account.getDomain(), id).isPresent()) {
            throw ApiException.conflict("DOMAIN_TAKEN", "Another account now uses this domain; merge or rename it first.");
        }
        Instant deletedAt = account.getDeletedAt();
        account.restore();
        accounts.flush();
        events.record(EventType.ACCOUNT_RESTORED, EntityType.ACCOUNT, id, me.id(), null);
        publisher.publishEvent(new RecordLifecycle.Restored(EntityType.ACCOUNT, id, deletedAt));
        return AccountView.of(account);
    }

    /** Recomputed after a deal is won, reopened, deleted or restored, so "client since" is always true. */
    public void refreshCustomerSince(Long accountId) {
        if (accountId == null) {
            return;
        }
        accounts.findById(accountId).ifPresent(a -> a.setCustomerSince(accounts.firstWin(accountId)));
    }

    private static void apply(Account a, AccountInput in, String domain, Changes changes) {
        a.setDomain(changes.track("domain", a.getDomain(), domain));
        a.setIndustry(changes.track("industry", a.getIndustry(), Text.clean(in.industry())));
        a.setPhone(changes.track("phone", a.getPhone(), Text.clean(in.phone())));
        a.setWebsite(changes.track("website", a.getWebsite(), Text.clean(in.website())));
        a.setCity(changes.track("city", a.getCity(), Text.clean(in.city())));
        a.setCountry(changes.track("country", a.getCountry(), Text.upper(in.country())));
        a.setSourceId(changes.track("sourceId", a.getSourceId(), in.sourceId()));
        a.setNotes(changes.track("notes", a.getNotes(), Text.clean(in.notes())));
    }

    /**
     * One live account per web domain, so two reps cannot unknowingly chase the same company. The
     * existing account's id is returned only if the caller may see it.
     */
    private void checkDomain(AccessScope scope, String domain, Long excludeId) {
        if (domain == null) {
            return;
        }
        accounts.findLiveByDomain(domain, excludeId).ifPresent(existing -> {
            throw ApiException.conflict("DOMAIN_TAKEN", "An account with the domain " + domain + " already exists.")
                    .with("existingId", scope.includes(existing.getOwnerId()) ? existing.getId() : null);
        });
    }
}
