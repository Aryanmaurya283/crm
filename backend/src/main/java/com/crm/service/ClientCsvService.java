package com.crm.service;

import com.crm.domain.Activity;
import com.crm.domain.Client;
import com.crm.domain.EventType;
import com.crm.domain.LeadSource;
import com.crm.domain.Notification;
import com.crm.domain.Role;
import com.crm.domain.Stage;
import com.crm.domain.User;
import com.crm.live.EventService;
import com.crm.live.NotificationService;
import com.crm.repo.ClientRepository;
import com.crm.repo.UserRepository;
import com.crm.security.CurrentUser;
import com.crm.web.ApiException;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * CSV export (clients, activities) and import (clients).
 *
 * <p>Import is forgiving about the file and strict about the data: columns may come in any order and
 * case ("Expected Value", "deal value", …), and an Excel byte-order mark is ignored. Each row is
 * validated on its own; good rows are imported and bad rows are reported back with their line numbers,
 * which is what users expect from a spreadsheet import.
 */
@Service
public class ClientCsvService {

    public record RowError(long line, String message) {}

    public record ImportResult(int imported, int skipped, List<RowError> errors) {}

    static final int MAX_ROWS = 5_000;
    private static final int MAX_REPORTED_ERRORS = 200;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    /** A signed plain number or phone like "+91 98765 43210": safe to leave unescaped. */
    private static final Pattern SIGNED_NUMBER = Pattern.compile("^[+-][\\d\\s().-]*$");

    private static final List<String> CLIENT_HEADERS = List.of("Name", "Company", "Email", "Phone", "Stage", "Source",
            "Expected value", "Closed value", "Owner", "Owner email", "Created", "Won on", "Notes");

    private final ClientRepository clients;
    private final UserRepository users;
    private final EventService events;
    private final NotificationService notifications;
    private final DateTimeFormatter date;
    private final DateTimeFormatter dateTime;

    public ClientCsvService(ClientRepository clients, UserRepository users, EventService events,
                            NotificationService notifications, ZoneId businessZone) {
        this.clients = clients;
        this.users = users;
        this.events = events;
        this.notifications = notifications;
        this.date = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(businessZone);
        this.dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(businessZone);
    }

    // ---------------------------------------------------------------- export

    public byte[] exportClients(List<Client> rows) {
        return write(CLIENT_HEADERS, rows, c -> List.of(
                c.getName(), nz(c.getCompany()), nz(c.getEmail()), nz(c.getPhone()), c.getStage().label(),
                c.getSource().label(), c.getExpectedValue().toPlainString(),
                c.getClosedValue() == null ? "" : c.getClosedValue().toPlainString(),
                c.getOwner().getName(), c.getOwner().getEmail(), date.format(c.getCreatedAt()),
                c.getConvertedAt() == null ? "" : date.format(c.getConvertedAt()), nz(c.getNotes())));
    }

    public byte[] exportActivities(List<Activity> rows) {
        return write(List.of("When", "Marketing person", "Type", "Client", "Company", "Stage", "Description"), rows,
                a -> List.of(dateTime.format(a.getOccurredAt()), a.getUser().getName(), capitalise(a.getType().name()),
                        a.getClient().getName(), nz(a.getClient().getCompany()), a.getClient().getStage().label(),
                        a.getDescription()));
    }

    public byte[] importTemplate() {
        return write(List.of("Name", "Company", "Email", "Phone", "Stage", "Source", "Expected value", "Owner email", "Notes"),
                List.of(List.of("Rohit Mehta", "Mehta Textiles", "rohit@example.com", "+91 98765 43210", "Lead",
                        "Referral", "150000", "", "Met at trade fair")),
                Function.identity());
    }

    /**
     * UTF-8 with a byte-order mark so Excel shows ₹ and non-English names correctly, and every cell
     * guarded against formula injection.
     */
    private <T> byte[] write(List<String> headers, List<T> rows, Function<T, List<String>> toCells) {
        StringWriter out = new StringWriter().append('\uFEFF');
        try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.EXCEL)) {
            printer.printRecord(headers);
            for (T row : rows) {
                printer.printRecord(toCells.apply(row).stream().map(ClientCsvService::safeCell).toList());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * CSV/formula injection: a cell like {@code =HYPERLINK(...)} would run as a formula when the file is
     * opened in Excel. Prefixing a quote makes it plain text. Phone numbers like "+91 98…" are left alone.
     */
    static String safeCell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        char first = value.charAt(0);
        boolean risky = first == '=' || first == '@' || first == '\t' || first == '\r'
                || ((first == '+' || first == '-') && !SIGNED_NUMBER.matcher(value).matches());
        return risky ? "'" + value : value;
    }

    // ---------------------------------------------------------------- import

    /**
     * Marketing persons always import into their own name. Admins choose an owner per row with an
     * "Owner email" column, or a default owner for the whole file.
     */
    @Transactional
    public ImportResult importClients(CurrentUser me, String csv, Long defaultOwnerId) {
        User actor = users.findById(me.id()).orElseThrow();
        User defaultOwner = me.isAdmin() ? (defaultOwnerId == null ? null : marketingPerson(defaultOwnerId)) : actor;

        List<CSVRecord> records = parse(csv);
        Map<String, String> columns = columns(records.isEmpty() ? null : records.get(0));

        Set<String> emails = new HashSet<>(clients.allEmails());
        Set<String> phones = new HashSet<>();
        clients.allPhones().forEach(p -> phones.add(phoneKey(p)));
        Map<String, Optional<User>> ownersByEmail = new HashMap<>();

        List<RowError> errors = new ArrayList<>();
        Map<User, Integer> importedPerOwner = new LinkedHashMap<>();
        int imported = 0;
        int skipped = 0;

        for (CSVRecord record : records) {
            long line = record.getRecordNumber() + 1;   // +1 for the header line
            try {
                Client client = toClient(record, columns, me.isAdmin(), defaultOwner, ownersByEmail);
                String email = client.getEmail() == null ? null : client.getEmail().toLowerCase();
                String phone = client.getPhone() == null ? null : phoneKey(client.getPhone());
                if (email != null && emails.contains(email)) {
                    throw new RowProblem("Skipped: a client with email " + client.getEmail() + " already exists");
                }
                if (phone != null && !phone.isEmpty() && phones.contains(phone)) {
                    throw new RowProblem("Skipped: a client with phone " + client.getPhone() + " already exists");
                }
                clients.save(client);
                if (email != null) emails.add(email);
                if (phone != null && !phone.isEmpty()) phones.add(phone);
                importedPerOwner.merge(client.getOwner(), 1, Integer::sum);
                imported++;
            } catch (RowProblem problem) {
                skipped++;
                if (errors.size() < MAX_REPORTED_ERRORS) {
                    errors.add(new RowError(line, problem.getMessage()));
                }
            }
        }

        if (imported > 0) {
            events.record(actor, null, EventType.CLIENTS_IMPORTED,
                    "imported " + imported + " client" + (imported == 1 ? "" : "s") + " from a CSV file");
            importedPerOwner.forEach((owner, count) -> {
                if (!owner.getId().equals(actor.getId())) {
                    notifications.notify(owner.getId(), Notification.Type.CLIENT_ASSIGNED,
                            count + " new client" + (count == 1 ? "" : "s") + " assigned to you",
                            "Imported from CSV by " + actor.getName(), "/clients");
                }
            });
        }
        return new ImportResult(imported, skipped, errors);
    }

    private List<CSVRecord> parse(String csv) {
        String text = csv.startsWith("\uFEFF") ? csv.substring(1) : csv;
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true).setIgnoreHeaderCase(true)
                .setTrim(true).setIgnoreEmptyLines(true).setAllowMissingColumnNames(true)
                .get();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            List<CSVRecord> records = parser.getRecords();
            if (records.size() > MAX_ROWS) {
                throw ApiException.badRequest("A file can have at most " + MAX_ROWS + " rows; split it into smaller files");
            }
            if (!records.isEmpty() || !parser.getHeaderNames().isEmpty()) {
                return records;
            }
            throw ApiException.badRequest("The file is empty");
        } catch (IOException | UncheckedIOException | IllegalArgumentException e) {
            throw ApiException.badRequest("Could not read the file as CSV: " + e.getMessage());
        }
    }

    /** Maps our field names to the file's actual header names, matching loosely ("Expected Value" → value). */
    private static Map<String, String> columns(CSVRecord first) {
        Map<String, String> found = new HashMap<>();
        if (first == null) {
            return found;
        }
        Map<String, List<String>> aliases = Map.of(
                "name", List.of("name", "fullname", "clientname", "contactname"),
                "company", List.of("company", "companyname", "organisation", "organization", "business"),
                "email", List.of("email", "emailaddress", "mail"),
                "phone", List.of("phone", "mobile", "phonenumber", "contactnumber", "mobilenumber"),
                "stage", List.of("stage", "status"),
                "source", List.of("source", "leadsource"),
                "value", List.of("expectedvalue", "value", "dealvalue", "amount", "dealamount"),
                "owner", List.of("owneremail", "owner", "assignedto"),
                "notes", List.of("notes", "note", "comments", "remarks"));
        for (String header : first.getParser().getHeaderNames()) {
            String key = header.toLowerCase().replaceAll("[^a-z]", "");
            aliases.forEach((field, names) -> {
                if (names.contains(key)) {
                    found.putIfAbsent(field, header);
                }
            });
        }
        if (!found.containsKey("name")) {
            throw ApiException.badRequest("The file needs a \"Name\" column. Download the template to see the expected format.");
        }
        return found;
    }

    private Client toClient(CSVRecord r, Map<String, String> columns, boolean admin, User defaultOwner,
                            Map<String, Optional<User>> ownersByEmail) {
        String name = get(r, columns, "name");
        if (name == null) throw new RowProblem("Name is missing");
        if (name.length() > 160) throw new RowProblem("Name is longer than 160 characters");

        Client c = new Client();
        c.setName(name);
        c.setCompany(limit(get(r, columns, "company"), 160, "Company"));
        String email = get(r, columns, "email");
        if (email != null && !EMAIL.matcher(email).matches()) throw new RowProblem("\"" + email + "\" is not a valid email");
        c.setEmail(limit(email, 160, "Email"));
        c.setPhone(limit(get(r, columns, "phone"), 40, "Phone"));
        c.setNotes(limit(get(r, columns, "notes"), 5000, "Notes"));

        String stageText = get(r, columns, "stage");
        Stage stage = stageText == null ? Stage.LEAD : Arrays.stream(Stage.values())
                .filter(s -> s.name().equalsIgnoreCase(stageText) || s.label().equalsIgnoreCase(stageText))
                .findFirst().orElseThrow(() -> new RowProblem("Stage \"" + stageText + "\" should be Lead, Prospect or Client"));
        c.setStage(stage);

        String sourceText = get(r, columns, "source");
        c.setSource(sourceText == null ? LeadSource.OTHER : LeadSource.parse(sourceText)
                .orElseThrow(() -> new RowProblem("Unknown source \"" + sourceText + "\"")));

        c.setExpectedValue(money(get(r, columns, "value")));
        if (stage == Stage.CLIENT) {
            c.setClosedValue(c.getExpectedValue());
            c.setConvertedAt(Instant.now());
        }

        User owner = defaultOwner;
        String ownerEmail = admin ? get(r, columns, "owner") : null;
        if (ownerEmail != null) {
            owner = ownersByEmail.computeIfAbsent(ownerEmail.toLowerCase(), e -> users.findByEmailIgnoreCase(e)
                            .filter(u -> u.getRole() == Role.MARKETING && u.isActive()))
                    .orElseThrow(() -> new RowProblem("No active marketing person with email " + ownerEmail));
        }
        if (owner == null) throw new RowProblem("No owner: add an \"Owner email\" column or choose a default owner");
        c.setOwner(owner);
        return c;
    }

    private static BigDecimal money(String text) {
        if (text == null) {
            return BigDecimal.ZERO;
        }
        String cleaned = text.replaceAll("[₹,\\s]|(?i)rs\\.?|(?i)inr", "");
        try {
            BigDecimal value = new BigDecimal(cleaned);
            if (value.signum() < 0) throw new RowProblem("Expected value can't be negative");
            if (value.scale() > 2 || value.precision() - value.scale() > 12) throw new RowProblem("Expected value \"" + text + "\" is out of range");
            return value;
        } catch (NumberFormatException e) {
            throw new RowProblem("Expected value \"" + text + "\" is not a number");
        }
    }

    private static String get(CSVRecord r, Map<String, String> columns, String field) {
        String header = columns.get(field);
        if (header == null || !r.isMapped(header) || !r.isSet(header)) {
            return null;
        }
        String value = r.get(header).trim();
        return value.isEmpty() ? null : value;
    }

    private static String limit(String value, int max, String field) {
        if (value != null && value.length() > max) throw new RowProblem(field + " is longer than " + max + " characters");
        return value;
    }

    /** Compares phones by their last 10 digits, so "+91 98765-43210" and "9876543210" match. */
    private static String phoneKey(String phone) {
        String digits = phone.replaceAll("\\D", "");
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    private User marketingPerson(Long id) {
        return users.findById(id).filter(u -> u.getRole() == Role.MARKETING && u.isActive())
                .orElseThrow(() -> ApiException.badRequest("Choose an active marketing person as the default owner"));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String capitalise(String s) {
        return s.charAt(0) + s.substring(1).toLowerCase();
    }

    /** A problem with one row; the row is skipped and reported, the rest of the file continues. */
    private static class RowProblem extends RuntimeException {
        RowProblem(String message) {
            super(message, null, false, false);
        }
    }
}
