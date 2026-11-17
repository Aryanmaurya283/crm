package com.crm.sales.contact;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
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
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ContactService {

    private final ContactRepository contacts;
    private final Records records;
    private final AccessScopes scopes;
    private final Ownership ownership;
    private final Lookups lookups;
    private final CurrentTenant tenant;
    private final EventLog events;
    private final ApplicationEventPublisher publisher;
    private final EntityManager em;

    public ContactService(ContactRepository contacts, Records records, AccessScopes scopes, Ownership ownership,
                          Lookups lookups, CurrentTenant tenant, EventLog events, ApplicationEventPublisher publisher,
                          EntityManager em) {
        this.contacts = contacts;
        this.records = records;
        this.scopes = scopes;
        this.ownership = ownership;
        this.lookups = lookups;
        this.tenant = tenant;
        this.events = events;
        this.publisher = publisher;
        this.em = em;
    }

    /** The editable fields; on update the whole record is replaced and {@code version} must match. */
    public record ContactInput(Integer version,
                               @NotBlank @Size(max = 80) String firstName,
                               @Size(max = 80) String lastName,
                               @Email @Size(max = 254) String email,
                               @Size(max = 32) String phone,
                               @Size(max = 120) String jobTitle,
                               Long accountId,
                               Integer sourceId,
                               Long ownerId,
                               @Size(max = 20000) String notes) {}

    public record ListFilter(String q, String phone, Long accountId, Long ownerId, boolean deleted, String cursor,
                             Integer limit) {}

    @Transactional(readOnly = true)
    public CursorPage<ContactView> list(CurrentUser me, ListFilter f) {
        AccessScope scope = scopes.of(me);
        int size = CursorPage.size(f.limit());
        JpqlQuery query = new JpqlQuery("select c from Contact c")
                .where(f.deleted() ? "c.deletedAt is not null" : "c.deletedAt is null")
                .whereIfPresent(f.ownerId(), "c.ownerId = :ownerId", "ownerId")
                .whereIfPresent(f.accountId(), "c.accountId = :accountId", "accountId");
        if (!scope.all()) {
            query.where("c.ownerId in :scope", "scope", scope.userIds());
        }
        String q = Text.clean(f.q());
        if (q != null) {
            // Name anywhere (trigram index), or an exact email
            query.where("(lower(concat(c.firstName, ' ', coalesce(c.lastName, ''))) like :q escape '!' or lower(c.email) = :email)",
                    "q", JpqlQuery.contains(q)).param("email", q.toLowerCase());
        }
        if (Text.clean(f.phone()) != null) {
            // "Who is calling me?": matches however the number was typed when the contact was saved
            String e164 = Normalize.phoneE164(f.phone(), region());
            query.where("c.phoneE164 = :phone", "phone", e164 == null ? "" : e164);
        }
        Cursor after = Cursor.decode(f.cursor());
        if (after != null) {
            query.where("(c.updatedAt < :at or (c.updatedAt = :at and c.id < :id))", "at", after.at()).param("id", after.id());
        }
        List<Contact> rows = query.fetch(em, Contact.class, "c.updatedAt desc, c.id desc", size + 1);
        Map<Long, String> accountNames = records.accountNames(rows.stream().map(Contact::getAccountId).toList());
        return CursorPage.of(rows, size, c -> new Cursor(c.getUpdatedAt(), c.getId()),
                c -> ContactView.of(c, accountNames.get(c.getAccountId())));
    }

    @Transactional(readOnly = true)
    public ContactView get(CurrentUser me, long id) {
        return view(records.contact(scopes.of(me), id));
    }

    public ContactView create(CurrentUser me, ContactInput in) {
        AccessScope scope = scopes.of(me);
        long owner = ownership.resolve(me, scope, in.ownerId(), null);
        checkAccount(scope, null, in.accountId());
        checkEmail(scope, in.email(), null);
        lookups.checkSource(null, in.sourceId());

        Contact contact = new Contact(in.firstName().trim(), owner, me.id());
        apply(contact, in, new Changes());
        contacts.saveAndFlush(contact);
        events.record(EventType.CONTACT_CREATED, EntityType.CONTACT, contact.getId(), me.id(),
                Map.of("name", contact.fullName(), "ownerId", owner));
        return view(contact);
    }

    /** Used by CSV import, which has already validated and de-duplicated the row. */
    public Contact createImported(CurrentUser me, long owner, ContactInput in) {
        Contact contact = new Contact(in.firstName().trim(), owner, me.id());
        apply(contact, in, new Changes());
        return contacts.save(contact);
    }

    public ContactView update(CurrentUser me, long id, ContactInput in) {
        AccessScope scope = scopes.of(me);
        Contact contact = records.contact(scope, id);
        contact.checkVersion(in.version());
        long owner = ownership.resolve(me, scope, in.ownerId(), contact.getOwnerId());
        checkAccount(scope, contact.getAccountId(), in.accountId());
        checkEmail(scope, in.email(), id);
        lookups.checkSource(contact.getSourceId(), in.sourceId());

        Changes changes = new Changes();
        contact.setFirstName(changes.track("firstName", contact.getFirstName(), in.firstName().trim()));
        apply(contact, in, changes);
        long previousOwner = contact.getOwnerId();
        contact.setOwnerId(changes.track("ownerId", previousOwner, owner));
        if (changes.isEmpty()) {
            return view(contact);
        }
        contacts.flush();
        events.record(EventType.CONTACT_UPDATED, EntityType.CONTACT, id, me.id(), changes.asPayload());
        if (previousOwner != owner) {
            events.record(EventType.CONTACT_REASSIGNED, EntityType.CONTACT, id, me.id(), Map.of("from", previousOwner, "to", owner));
        }
        return view(contact);
    }

    /** Refused while an open deal has this contact as its only party (it would be left with nobody). */
    public void delete(CurrentUser me, long id) {
        Contact contact = records.contact(scopes.of(me), id);
        if (contacts.openDealsOnlyWith(id) > 0) {
            throw ApiException.conflict("HAS_OPEN_DEALS", "Close or move this contact's open deals before deleting them.");
        }
        contact.delete();
        contacts.flush();
        events.record(EventType.CONTACT_DELETED, EntityType.CONTACT, id, me.id(), Map.of("name", contact.fullName()));
        publisher.publishEvent(new RecordLifecycle.Deleted(EntityType.CONTACT, id, contact.getDeletedAt()));
    }

    public ContactView restore(CurrentUser me, long id) {
        Contact contact = records.includingDeleted(scopes.of(me), contacts.findById(id), "Contact");
        if (!contact.isDeleted()) {
            return view(contact);
        }
        if (contact.getEmail() != null && contacts.findLiveByEmail(contact.getEmail(), id).isPresent()) {
            throw ApiException.conflict("EMAIL_TAKEN", "Another contact now uses this email; merge or change it first.");
        }
        Instant deletedAt = contact.getDeletedAt();
        contact.restore();
        contacts.flush();
        events.record(EventType.CONTACT_RESTORED, EntityType.CONTACT, id, me.id(), null);
        publisher.publishEvent(new RecordLifecycle.Restored(EntityType.CONTACT, id, deletedAt));
        return view(contact);
    }

    /** The default region for phones typed without a country code, from the company's locale. */
    public String region() {
        return Normalize.regionOf(tenant.get().getLocale());
    }

    private void apply(Contact c, ContactInput in, Changes changes) {
        c.setLastName(changes.track("lastName", c.getLastName(), Text.clean(in.lastName())));
        c.setEmail(changes.track("email", c.getEmail(), Text.clean(in.email())));
        String phone = Text.clean(in.phone());
        c.setPhone(changes.track("phone", c.getPhone(), phone));
        c.setPhoneE164(Normalize.phoneE164(phone, region()));
        c.setJobTitle(changes.track("jobTitle", c.getJobTitle(), Text.clean(in.jobTitle())));
        c.setAccountId(changes.track("accountId", c.getAccountId(), in.accountId()));
        c.setSourceId(changes.track("sourceId", c.getSourceId(), in.sourceId()));
        c.setNotes(changes.track("notes", c.getNotes(), Text.clean(in.notes())));
    }

    private ContactView view(Contact c) {
        return ContactView.of(c, c.getAccountId() == null ? null : records.accountNames(List.of(c.getAccountId())).get(c.getAccountId()));
    }

    /** A contact keeps a link to an account that was deleted later, but new links must be to live, visible accounts. */
    private void checkAccount(AccessScope scope, Long current, Long requested) {
        if (requested != null && !Objects.equals(current, requested)) {
            records.linkableAccount(scope, requested);
        }
    }

    /** One live contact per email address (case-insensitive). */
    private void checkEmail(AccessScope scope, String email, Long excludeId) {
        String cleaned = Text.clean(email);
        if (cleaned == null) {
            return;
        }
        contacts.findLiveByEmail(cleaned, excludeId).ifPresent(existing -> {
            throw ApiException.conflict("EMAIL_TAKEN", "A contact with this email already exists.")
                    .with("existingId", scope.includes(existing.getOwnerId()) ? existing.getId() : null);
        });
    }
}
