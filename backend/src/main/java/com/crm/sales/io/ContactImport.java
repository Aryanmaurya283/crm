package com.crm.sales.io;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.account.Account;
import com.crm.sales.account.AccountRepository;
import com.crm.sales.contact.ContactRepository;
import com.crm.sales.contact.ContactService;
import com.crm.sales.contact.ContactService.ContactInput;
import com.crm.sales.settings.Choice;
import com.crm.sales.settings.LeadSourceRepository;
import com.crm.shared.Text;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.web.ApiException;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Imports contacts from a spreadsheet, the usual way a team's existing leads get into a new CRM.
 *
 * <ul>
 *   <li><b>Preview first:</b> with {@code dryRun} everything is checked and counted, then rolled back.</li>
 *   <li><b>Flexible headers:</b> "First name", "first_name" and "FIRSTNAME" all work; only a first name (or name) is required.</li>
 *   <li><b>No duplicates:</b> rows whose email already exists, in the CRM or earlier in the same file, are skipped.</li>
 *   <li><b>Companies:</b> the "Company" column links to an existing account of that name, or creates one.</li>
 *   <li><b>Partial success:</b> valid rows are imported; each invalid row is reported with its line number.</li>
 * </ul>
 */
@Service
public class ContactImport {

    static final int MAX_ROWS = 5000;
    private static final int MAX_REPORTED_ERRORS = 200;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final ContactService contactService;
    private final ContactRepository contacts;
    private final AccountRepository accounts;
    private final LeadSourceRepository sources;
    private final AccessScopes scopes;
    private final EventLog events;
    private final EntityManager em;

    public ContactImport(ContactService contactService, ContactRepository contacts, AccountRepository accounts,
                         LeadSourceRepository sources, AccessScopes scopes, EventLog events, EntityManager em) {
        this.contactService = contactService;
        this.contacts = contacts;
        this.accounts = accounts;
        this.sources = sources;
        this.scopes = scopes;
        this.events = events;
        this.em = em;
    }

    public record RowError(long line, String message) {}

    public record Result(boolean dryRun, int rows, int created, int duplicates, int accountsCreated, int failed,
                         List<RowError> errors) {}

    private record Row(ContactInput input, String company) {}

    @Transactional
    public Result run(CurrentUser me, InputStream file, boolean dryRun) throws IOException {
        AccessScope scope = scopes.of(me);
        Map<String, Integer> sourceIds = new HashMap<>();
        sources.findAll().stream().filter(Choice::isActive)
                .forEach(s -> sourceIds.put(s.getName().toLowerCase(Locale.ROOT), s.getId()));

        List<RowError> errors = new ArrayList<>();
        List<Row> valid = new ArrayList<>();
        int rowCount = 0;
        int failed = 0;
        try (Reader reader = new InputStreamReader(file, StandardCharsets.UTF_8);
             CSVParser csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setIgnoreEmptyLines(true)
                     .setTrim(true).setAllowMissingColumnNames(true).get().parse(reader)) {
            Map<String, String> columns = columns(csv.getHeaderNames());
            if (!columns.containsKey("firstname") && !columns.containsKey("name")) {
                throw ApiException.badRequest("MISSING_COLUMN", "The file needs a \"First name\" or \"Name\" column.");
            }
            for (CSVRecord record : csv) {
                if (++rowCount > MAX_ROWS) {
                    throw ApiException.badRequest("TOO_MANY_ROWS", "Import at most " + MAX_ROWS + " rows at a time; split the file.");
                }
                long line = record.getRecordNumber() + 1;
                try {
                    valid.add(parse(record, columns, sourceIds));
                } catch (IllegalArgumentException e) {
                    failed++;
                    if (errors.size() < MAX_REPORTED_ERRORS) {
                        errors.add(new RowError(line, e.getMessage()));
                    }
                }
            }
        }

        int created = 0;
        int duplicates = 0;
        Set<String> seenEmails = new HashSet<>();
        Map<String, Long> accountIds = new HashMap<>();
        int accountsCreated = 0;
        for (Row row : valid) {
            String email = row.input().email();
            if (email != null && (!seenEmails.add(email.toLowerCase(Locale.ROOT)) || contacts.findLiveByEmail(email, null).isPresent())) {
                duplicates++;
                continue;
            }
            Long accountId = null;
            if (row.company() != null) {
                String key = row.company().toLowerCase(Locale.ROOT);
                accountId = accountIds.get(key);
                if (accountId == null) {
                    accountId = findAccount(scope, row.company());
                    if (accountId == null) {
                        Account account = accounts.save(new Account(row.company(), me.id(), me.id()));
                        accountId = account.getId();
                        accountsCreated++;
                    }
                    accountIds.put(key, accountId);
                }
            }
            ContactInput in = row.input();
            contactService.createImported(me, me.id(), new ContactInput(null, in.firstName(), in.lastName(), in.email(),
                    in.phone(), in.jobTitle(), accountId, in.sourceId(), null, null));
            created++;
            if (created % 500 == 0) {
                // Keep the persistence context small on big files
                em.flush();
                em.clear();
            }
        }

        if (dryRun) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } else {
            events.record(EventType.RECORDS_IMPORTED, EntityType.CONTACT, null, me.id(), Map.of(
                    "created", created, "duplicates", duplicates, "accountsCreated", accountsCreated, "failed", failed));
        }
        return new Result(dryRun, rowCount, created, duplicates, accountsCreated, failed, errors);
    }

    /** Maps known column keys to the file's actual header names. */
    private static Map<String, String> columns(List<String> headers) {
        Map<String, String> aliases = Map.ofEntries(
                Map.entry("firstname", "firstname"), Map.entry("first", "firstname"), Map.entry("givenname", "firstname"),
                Map.entry("lastname", "lastname"), Map.entry("last", "lastname"), Map.entry("surname", "lastname"),
                Map.entry("name", "name"), Map.entry("fullname", "name"), Map.entry("contactname", "name"),
                Map.entry("email", "email"), Map.entry("emailaddress", "email"), Map.entry("mail", "email"),
                Map.entry("phone", "phone"), Map.entry("mobile", "phone"), Map.entry("phonenumber", "phone"),
                Map.entry("mobilenumber", "phone"),
                Map.entry("jobtitle", "jobtitle"), Map.entry("title", "jobtitle"), Map.entry("designation", "jobtitle"),
                Map.entry("company", "company"), Map.entry("account", "company"), Map.entry("organisation", "company"),
                Map.entry("organization", "company"), Map.entry("companyname", "company"),
                Map.entry("source", "source"), Map.entry("leadsource", "source"));
        Map<String, String> columns = new HashMap<>();
        for (String header : headers) {
            String key = aliases.get(Csv.headerKey(header));
            if (key != null) {
                columns.putIfAbsent(key, header);
            }
        }
        return columns;
    }

    private static Row parse(CSVRecord record, Map<String, String> columns, Map<String, Integer> sourceIds) {
        String first = value(record, columns, "firstname", 80, "First name");
        String last = value(record, columns, "lastname", 80, "Last name");
        String full = value(record, columns, "name", 161, "Name");
        if (first == null && full != null) {
            int space = full.indexOf(' ');
            first = space < 0 ? full : full.substring(0, space);
            last = last != null ? last : space < 0 ? null : Text.clean(full.substring(space + 1));
        }
        if (first == null) {
            throw new IllegalArgumentException("First name is empty.");
        }
        if (first.length() > 80 || (last != null && last.length() > 80)) {
            throw new IllegalArgumentException("Names can be at most 80 characters.");
        }
        String email = value(record, columns, "email", 254, "Email");
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new IllegalArgumentException("\"" + email + "\" is not a valid email.");
        }
        Integer sourceId = null;
        String source = value(record, columns, "source", 60, "Source");
        if (source != null) {
            sourceId = sourceIds.get(source.toLowerCase(Locale.ROOT));
            if (sourceId == null) {
                throw new IllegalArgumentException("Unknown lead source \"" + source + "\". Add it in Settings first.");
            }
        }
        ContactInput input = new ContactInput(null, first, last, email,
                value(record, columns, "phone", 32, "Phone"), value(record, columns, "jobtitle", 120, "Job title"),
                null, sourceId, null, null);
        return new Row(input, value(record, columns, "company", 200, "Company"));
    }

    private static String value(CSVRecord record, Map<String, String> columns, String key, int max, String label) {
        String header = columns.get(key);
        if (header == null || !record.isSet(header)) {
            return null;
        }
        String value = Text.clean(record.get(header));
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException(label + " is longer than " + max + " characters.");
        }
        return value;
    }

    /** An existing live account with exactly this name (ignoring case) that the importer can see. */
    private Long findAccount(AccessScope scope, String name) {
        String jpql = "select a.id from Account a where lower(a.name) = :name and a.deletedAt is null"
                + (scope.all() ? "" : " and a.ownerId in :scope") + " order by a.id";
        var query = em.createQuery(jpql, Long.class).setParameter("name", name.toLowerCase(Locale.ROOT)).setMaxResults(1);
        if (!scope.all()) {
            query.setParameter("scope", scope.userIds());
        }
        return query.getResultStream().findFirst().orElse(null);
    }
}
