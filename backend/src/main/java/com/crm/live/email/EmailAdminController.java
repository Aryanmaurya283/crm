package com.crm.live.email;

import com.crm.identity.security.CurrentUser;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets admins see whether email is actually being delivered, and act on it. The web app shows admins a
 * warning banner whenever {@link EmailStatus#healthy()} is false, so a wrong mail password or a mail
 * server that is down is noticed within minutes, not after people complain that reminders stopped.
 */
@RestController
@RequestMapping("/api/v1/admin/email")
@PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
public class EmailAdminController {

    /** An email still waiting this long means the mail server is not accepting mail. */
    private static final int STUCK_MINUTES = 15;

    private final JdbcTemplate jdbc;
    private final EmailOutbox outbox;
    private final String host;
    private final int port;

    public EmailAdminController(JdbcTemplate jdbc, EmailOutbox outbox, @Value("${spring.mail.host:}") String host,
                                @Value("${spring.mail.port:587}") int port) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.host = host;
        this.port = port;
    }

    /**
     * @param server         where mail is sent, or null when no mail server is configured (emails are only logged)
     * @param failedRecently emails given up on in the last 7 days
     * @param lastError      the mail server's most recent complaint, to tell the admin what to fix
     */
    public record EmailStatus(String server, boolean healthy, long pending, long failedRecently, Instant oldestPendingAt,
                              String lastError) {}

    public record OutboxEmail(long id, String to, String subject, String status, int attempts, String lastError,
                              Instant createdAt, Instant sentAt) {}

    @GetMapping("/status")
    public EmailStatus status() {
        int tenantId = TenantContext.require();
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE status = 'FAILED' AND created_at > now() - interval '7 days') AS failed,
                       min(created_at) FILTER (WHERE status = 'PENDING') AS oldest,
                       (SELECT last_error FROM email_outbox e
                        WHERE e.tenant_id = ? AND e.last_error IS NOT NULL AND e.status <> 'SENT'
                        ORDER BY e.next_attempt_at DESC LIMIT 1) AS last_error
                FROM email_outbox WHERE tenant_id = ? AND status <> 'SENT'
                """,
                (rs, i) -> {
                    Timestamp oldest = rs.getTimestamp("oldest");
                    Instant oldestAt = oldest == null ? null : oldest.toInstant();
                    long failed = rs.getLong("failed");
                    boolean stuck = oldestAt != null && oldestAt.isBefore(Instant.now().minusSeconds(STUCK_MINUTES * 60L));
                    return new EmailStatus(server(), failed == 0 && !stuck, rs.getLong("pending"), failed, oldestAt,
                            rs.getString("last_error"));
                },
                tenantId, tenantId);
    }

    /** The latest emails, newest first; {@code status} narrows to PENDING, SENT or FAILED. */
    @GetMapping("/recent")
    public List<OutboxEmail> recent(@RequestParam(required = false) String status) {
        if (status != null && !List.of("PENDING", "SENT", "FAILED").contains(status)) {
            throw ApiException.badRequest("BAD_STATUS", "Status must be PENDING, SENT or FAILED.");
        }
        return jdbc.query("""
                SELECT id, to_email, subject, status::text AS status, attempts, last_error, created_at, sent_at
                FROM email_outbox
                WHERE tenant_id = ? AND (CAST(? AS text) IS NULL OR status = CAST(? AS email_status))
                ORDER BY id DESC LIMIT 50
                """,
                (rs, i) -> new OutboxEmail(rs.getLong("id"), rs.getString("to_email"), rs.getString("subject"),
                        rs.getString("status"), rs.getInt("attempts"), rs.getString("last_error"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant()),
                TenantContext.require(), status, status);
    }

    /** Puts failed emails back in the queue with fresh attempts, after the cause has been fixed. */
    @PostMapping("/retry-failed")
    public int retryFailed() {
        return jdbc.update("""
                UPDATE email_outbox SET status = 'PENDING', attempts = 0, next_attempt_at = now()
                WHERE tenant_id = ? AND status = 'FAILED'
                """, TenantContext.require());
    }

    @PostMapping("/{id}/retry")
    public void retry(@PathVariable long id) {
        int n = jdbc.update("""
                UPDATE email_outbox SET status = 'PENDING', attempts = 0, next_attempt_at = now()
                WHERE id = ? AND tenant_id = ? AND status = 'FAILED'
                """, id, TenantContext.require());
        if (n == 0) {
            throw ApiException.notFound("Failed email");
        }
    }

    /** Sends a test email to the admin asking, through the real queue, so it proves the whole path works. */
    @PostMapping("/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void sendTest(@AuthenticationPrincipal CurrentUser me) {
        record Me(String email, String timezone) {}
        Me who = jdbc.queryForObject("""
                SELECT u.email, tn.timezone FROM users u JOIN tenants tn ON tn.id = u.tenant_id WHERE u.id = ?
                """, (rs, i) -> new Me(rs.getString("email"), rs.getString("timezone")), me.id());
        String at = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm:ss a").format(Instant.now().atZone(ZoneId.of(who.timezone())));
        outbox.enqueue(me.tenantId(), me.id(), who.email(), "Pipewise test email",
                String.join("\n",
                        "Hi " + me.name().split(" ")[0] + ",",
                        "",
                        "This is a test email from Pipewise. If you are reading it, email delivery works:",
                        "overdue follow-ups and reminders will reach your team.",
                        "",
                        "Requested at " + at + " (" + who.timezone() + ")" + (server() == null ? "" : ", sent through " + server()) + "."),
                "test:" + UUID.randomUUID());
    }

    private String server() {
        return host.isBlank() ? null : host + ":" + port;
    }
}
