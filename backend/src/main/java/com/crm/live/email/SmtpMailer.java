package com.crm.live.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends through whatever SMTP server is configured (MAIL_HOST, MAIL_PORT, MAIL_USERNAME,
 * MAIL_PASSWORD): Microsoft 365, Google Workspace, Amazon SES's SMTP endpoint or the company's own
 * server all work, so the choice of provider is configuration, not code.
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
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        sender.getObject().send(message);
    }
}
