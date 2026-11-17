package com.crm.sales.io;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
import com.crm.identity.Tenant;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.web.ApiException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Downloads accounts, contacts or deals as CSV (UTF-8 with a byte-order mark, so Excel shows
 * non-English names correctly). Rows are streamed from the database straight to the response, so
 * a large export does not need memory proportional to its size. Only the caller's scope is
 * exported, and every export is audited: bulk export is how customer lists leave a company.
 */
@RestController
@RequestMapping("/api/v1/exports")
public class ExportController {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final JdbcTemplate jdbc;
    private final AccessScopes scopes;
    private final CurrentTenant tenant;
    private final EventLog events;

    public ExportController(JdbcTemplate jdbc, AccessScopes scopes, CurrentTenant tenant, EventLog events) {
        this.jdbc = jdbc;
        this.scopes = scopes;
        this.tenant = tenant;
        this.events = events;
    }

    private interface Column {
        String value(ResultSet rs) throws SQLException;
    }

    private record Export(String sql, List<String> headers, List<Column> columns) {}

    @GetMapping("/{kind}")
    @Transactional
    @PreAuthorize("hasAuthority('EXPORT_DATA')")
    public void export(@AuthenticationPrincipal CurrentUser me, @PathVariable String kind, HttpServletResponse response)
            throws IOException {
        Tenant t = tenant.get();
        ZoneId zone = ZoneId.of(t.getTimezone());
        Export export = switch (kind) {
            case "accounts" -> accounts(zone);
            case "contacts" -> contacts(zone);
            case "deals" -> deals(zone, t.getCurrency());
            default -> throw ApiException.notFound("Export");
        };

        // Plain SQL here, so the tenant (and the caller's scope) must be added explicitly
        AccessScope scope = scopes.of(me);
        List<Object> params = new ArrayList<>(List.of(t.getId()));
        String sql = export.sql();
        if (!scope.all()) {
            sql += " AND r.owner_id IN (" + String.join(",", scope.userIds().stream().map(id -> "?").toList()) + ")";
            params.addAll(scope.userIds());
        }
        sql += " ORDER BY r.id";

        response.setContentType("text/csv; charset=UTF-8");
        response.setHeader("Content-Disposition",
                "attachment; filename=\"" + kind + "-" + LocalDate.now(zone) + ".csv\"");
        Writer writer = response.getWriter();
        // Byte-order mark: without it Excel reads the file as ANSI and garbles non-English names
        writer.write(0xFEFF);
        CSVPrinter csv = new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setHeader(export.headers().toArray(String[]::new)).get());
        int[] rows = {0};
        // A cursor instead of loading every row: PostgreSQL streams in batches inside the transaction
        JdbcTemplate streaming = new JdbcTemplate(jdbc.getDataSource());
        streaming.setFetchSize(500);
        streaming.query(sql, rs -> {
            try {
                for (Column column : export.columns()) {
                    csv.print(Csv.safe(column.value(rs)));
                }
                csv.println();
                rows[0]++;
            } catch (IOException e) {
                throw new IllegalStateException("Client stopped the download", e);
            }
        }, params.toArray());
        csv.flush();
        events.record(EventType.RECORDS_EXPORTED, null, null, me.id(), Map.of("kind", kind, "rows", rows[0]));
    }

    private static Export accounts(ZoneId zone) {
        return new Export("""
                SELECT r.*, u.name AS owner_name, s.name AS source_name FROM accounts r
                JOIN users u ON u.id = r.owner_id LEFT JOIN lead_sources s ON s.id = r.source_id
                WHERE r.tenant_id = ? AND r.deleted_at IS NULL""",
                List.of("ID", "Name", "Domain", "Industry", "Phone", "Website", "City", "Country", "Source", "Owner",
                        "Client since", "Created"),
                List.of(rs -> rs.getString("id"), rs -> rs.getString("name"), rs -> rs.getString("domain"),
                        rs -> rs.getString("industry"), rs -> rs.getString("phone"), rs -> rs.getString("website"),
                        rs -> rs.getString("city"), rs -> rs.getString("country"), rs -> rs.getString("source_name"),
                        rs -> rs.getString("owner_name"), rs -> time(rs, "customer_since", zone), rs -> time(rs, "created_at", zone)));
    }

    private static Export contacts(ZoneId zone) {
        return new Export("""
                SELECT r.*, a.name AS account_name, u.name AS owner_name, s.name AS source_name FROM contacts r
                JOIN users u ON u.id = r.owner_id LEFT JOIN accounts a ON a.id = r.account_id
                LEFT JOIN lead_sources s ON s.id = r.source_id
                WHERE r.tenant_id = ? AND r.deleted_at IS NULL""",
                List.of("ID", "First name", "Last name", "Email", "Phone", "Job title", "Company", "Source", "Owner", "Created"),
                List.of(rs -> rs.getString("id"), rs -> rs.getString("first_name"), rs -> rs.getString("last_name"),
                        rs -> rs.getString("email"), rs -> rs.getString("phone"), rs -> rs.getString("job_title"),
                        rs -> rs.getString("account_name"), rs -> rs.getString("source_name"),
                        rs -> rs.getString("owner_name"), rs -> time(rs, "created_at", zone)));
    }

    private static Export deals(ZoneId zone, String tenantCurrency) {
        return new Export("""
                SELECT r.*, a.name AS account_name, trim(c.first_name || ' ' || coalesce(c.last_name, '')) AS contact_name,
                       st.name AS stage_name, st.kind::text AS status, u.name AS owner_name, cb.name AS closer_name,
                       lr.name AS lost_reason
                FROM deals r
                JOIN users u ON u.id = r.owner_id JOIN pipeline_stages st ON st.id = r.stage_id
                LEFT JOIN accounts a ON a.id = r.account_id LEFT JOIN contacts c ON c.id = r.contact_id
                LEFT JOIN users cb ON cb.id = r.closed_by LEFT JOIN lost_reasons lr ON lr.id = r.lost_reason_id
                WHERE r.tenant_id = ? AND r.deleted_at IS NULL""",
                List.of("ID", "Title", "Amount", "Currency", "Stage", "Status", "Account", "Contact", "Owner",
                        "Expected close", "Closed", "Won by", "Lost reason", "Created"),
                List.of(rs -> rs.getString("id"), rs -> rs.getString("title"),
                        rs -> money(rs.getLong("amount_minor"), rs.getString("currency")), rs -> rs.getString("currency"),
                        rs -> rs.getString("stage_name"), rs -> rs.getString("status"), rs -> rs.getString("account_name"),
                        rs -> rs.getString("contact_name"), rs -> rs.getString("owner_name"),
                        rs -> rs.getString("expected_close"), rs -> time(rs, "closed_at", zone),
                        rs -> rs.getString("closer_name"), rs -> rs.getString("lost_reason"), rs -> time(rs, "created_at", zone)));
    }

    /** 1234550 paise → "12345.50": spreadsheets read it as a number, with no float rounding on the way. */
    private static String money(long minor, String currency) {
        int digits = Math.max(0, Currency.getInstance(currency.trim()).getDefaultFractionDigits());
        return BigDecimal.valueOf(minor, digits).toPlainString();
    }

    /** In the company's time zone, as people expect to read it. */
    private static String time(ResultSet rs, String column, ZoneId zone) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant().atZone(zone).format(WHEN);
    }
}
