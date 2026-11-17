package com.crm.sales;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.account.Account;
import com.crm.sales.contact.Contact;
import com.crm.sales.deal.Deal;
import com.crm.shared.Text;
import com.crm.shared.persistence.JpqlQuery;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The search box: the best few accounts, contacts and deals for what was typed, within the
 * caller's scope. Name matching uses the trigram indexes, so "sharm" finds "Priya Sharma" without
 * scanning the table; an email or phone number finds the exact contact.
 */
@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    private static final int PER_KIND = 5;

    private final AccessScopes scopes;
    private final CurrentTenant tenant;
    private final EntityManager em;

    public SearchController(AccessScopes scopes, CurrentTenant tenant, EntityManager em) {
        this.scopes = scopes;
        this.tenant = tenant;
        this.em = em;
    }

    public record Hit(long id, String label, String detail) {}

    public record Results(List<Hit> accounts, List<Hit> contacts, List<Hit> deals) {}

    @GetMapping
    @Transactional(readOnly = true)
    public Results search(@AuthenticationPrincipal CurrentUser me, @RequestParam String q) {
        String text = Text.clean(q);
        // Below two characters nearly everything matches, and trigram indexes cannot help
        if (text == null || text.length() < 2) {
            return new Results(List.of(), List.of(), List.of());
        }
        AccessScope scope = scopes.of(me);
        String pattern = JpqlQuery.contains(text);

        List<Hit> accounts = scoped(new JpqlQuery("select a from Account a"), "a", scope)
                .where("a.deletedAt is null")
                .where("(lower(a.name) like :q escape '!' or lower(a.domain) like :q escape '!')", "q", pattern)
                .fetch(em, Account.class, "a.updatedAt desc", PER_KIND).stream()
                .map(a -> new Hit(a.getId(), a.getName(), a.getDomain())).toList();

        String e164 = Normalize.phoneE164(text, Normalize.regionOf(tenant.get().getLocale()));
        List<Hit> contacts = scoped(new JpqlQuery("select c from Contact c"), "c", scope)
                .where("c.deletedAt is null")
                .where("(lower(concat(c.firstName, ' ', coalesce(c.lastName, ''))) like :q escape '!'"
                        + " or lower(c.email) = :email or c.phoneE164 = :phone)", "q", pattern)
                .param("email", text.toLowerCase()).param("phone", e164 == null ? "" : e164)
                .fetch(em, Contact.class, "c.updatedAt desc", PER_KIND).stream()
                .map(c -> new Hit(c.getId(), c.fullName(), c.getEmail() != null ? c.getEmail() : c.getPhone())).toList();

        List<Hit> deals = scoped(new JpqlQuery("select d from Deal d"), "d", scope)
                .where("d.deletedAt is null")
                .where("lower(d.title) like :q escape '!'", "q", pattern)
                .fetch(em, Deal.class, "d.updatedAt desc", PER_KIND).stream()
                .map(d -> new Hit(d.getId(), d.getTitle(), null)).toList();

        return new Results(accounts, contacts, deals);
    }

    private static JpqlQuery scoped(JpqlQuery query, String alias, AccessScope scope) {
        return scope.all() ? query : query.where(alias + ".ownerId in :scope", "scope", scope.userIds());
    }
}
