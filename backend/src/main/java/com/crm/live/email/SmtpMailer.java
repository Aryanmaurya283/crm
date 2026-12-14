package com.crm.live.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Sends through whatever SMTP server is configured (MAIL_HOST, MAIL_PORT, MAIL_USERNAME,
 * MAIL_PASSWORD): Microsoft 365, Google Workspace, Amazon SES's SMTP endpoint or the company's own
 * server all work, so the choice of provider is configuration, not code.
 *
 * <ul>
 *   <li><b>UTF-8 always:</b> names like "प्रिया" and the ₹ sign arrive intact, whatever the
 *       server's default character set (Windows defaults to Cp1252).</li>
 *   <li><b>Marked as automatic</b> (RFC 3834 {@code Auto-Submitted}, and Exchange's
 *       {@code X-Auto-Response-Suppress}), so out-of-office replies do not bounce back to the sender
 *       mailbox, and mail servers know it is a notification, not a person writing.</li>
 *   <li><b>Permanent vs temporary failures:</b> a 5xx answer about the recipient or the message
 *       ("user unknown", "message rejected") becomes {@link Mailer.PermanentFailure}, so the outbox
 *       stops at once instead of retrying for hours. Connection problems, 4xx answers and failed
 *       logins stay temporary: they pass once the server is back or the password is fixed.</li>
 * </ul>
 *
 * <p>With no MAIL_HOST (local development) emails are only logged, so the app runs without a mail
 * server and the outbox still behaves as in production.
 */
@Component
public class SmtpMailer implements Mailer {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailer.class);

    private final ObjectProvider<JavaMailSender> sender;
    private final String host;
    private final String from;

    public SmtpMailer(ObjectProvider<JavaMailSender> sender, @Value("${spring.mail.host:}") String host,
                      @Value("${app.mail.from}") String from) {
        this.sender = sender;
        this.host = host;
        this.from = from;
    }

    @Override
    public void send(String to, String subject, String body) {
        if (host.isBlank()) {
            log.info("Email not sent (MAIL_HOST is not set). To: {} | Subject: {}\n{}", to, subject, body);
            return;
        }
        JavaMailSender mail = sender.getObject();
        MimeMessage message = compose(mail.createMimeMessage(), to, subject, body);
        try {
            mail.send(message);
        } catch (MailSendException e) {
            if (isPermanent(e)) {
                throw new PermanentFailure(e.getMessage(), e);
            }
            throw e;
        }
    }

    MimeMessage compose(MimeMessage message, String to, String subject, String body) {
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, false);
            message.setHeader("Auto-Submitted", "auto-generated");
            message.setHeader("X-Auto-Response-Suppress", "All");
            return message;
        } catch (MessagingException e) {
            // A malformed address can never be sent: retrying would not help
            throw new PermanentFailure("Cannot build the email: " + e.getMessage(), new MailPreparationException(e));
        }
    }

    /** True when the server gave a 5xx answer about this recipient or this message. */
    static boolean isPermanent(MailException e) {
        List<Throwable> causes = new ArrayList<>();
        if (e instanceof MailSendException send) {
            causes.addAll(send.getFailedMessages().values().stream().map(Throwable.class::cast).toList());
            causes.addAll(List.of(send.getMessageExceptions()));
        }
        causes.add(e.getCause());
        for (Throwable cause : causes) {
            // MessagingException chains its "next exception" as the cause, so this reaches the SMTP replies
            for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
                int code = t instanceof SMTPAddressFailedException a ? a.getReturnCode()
                        : t instanceof SMTPSendFailedException s ? s.getReturnCode()
                        : 0;
                if (code >= 500) {
                    return true;
                }
            }
        }
        return false;
    }
}
