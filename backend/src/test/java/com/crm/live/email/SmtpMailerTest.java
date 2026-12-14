package com.crm.live.email;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** How emails are built and how mail server answers are judged, without a mail server. */
class SmtpMailerTest {

    private final SmtpMailer mailer = new SmtpMailer(null, "smtp.example.com", "Pipewise <crm@example.com>");

    @Test
    void indianNamesAndTheRupeeSignSurviveWhateverTheServerCharsetIs() throws Exception {
        MimeMessage message = mailer.compose(new JavaMailSenderImpl().createMimeMessage(), "priya@example.com",
                "Overdue follow-up: प्रिया को कॉल करें", "Hi प्रिया,\n\nDeal worth ₹25,00,000 is waiting.");
        message.saveChanges();

        assertThat(message.getContentType()).containsIgnoringCase("charset=UTF-8");
        assertThat(message.getSubject()).isEqualTo("Overdue follow-up: प्रिया को कॉल करें");
        assertThat((String) message.getContent()).isEqualTo("Hi प्रिया,\n\nDeal worth ₹25,00,000 is waiting.");
        // On the wire the header is encoded ASCII, as the standards require
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        message.writeTo(raw);
        assertThat(raw.toString(StandardCharsets.US_ASCII)).contains("Subject: =?UTF-8?");
    }

    @Test
    void emailsAreMarkedAsAutomaticSoOutOfOfficeRepliesDoNotComeBack() throws Exception {
        MimeMessage message = mailer.compose(new JavaMailSenderImpl().createMimeMessage(), "priya@example.com", "S", "B");
        assertThat(message.getHeader("Auto-Submitted")).containsExactly("auto-generated");
        assertThat(message.getHeader("X-Auto-Response-Suppress")).containsExactly("All");
        assertThat(message.getFrom()[0].toString()).isEqualTo("Pipewise <crm@example.com>");
    }

    @Test
    void anUnknownRecipientIsPermanentButATemporaryRefusalIsNot() throws Exception {
        InternetAddress to = new InternetAddress("nobody@example.com");
        assertThat(SmtpMailer.isPermanent(new MailSendException("Failed",
                new SMTPAddressFailedException(to, "RCPT TO", 550, "5.1.1 User unknown")))).isTrue();
        assertThat(SmtpMailer.isPermanent(new MailSendException("Failed",
                new SMTPAddressFailedException(to, "RCPT TO", 452, "4.2.2 Mailbox full, try later")))).isFalse();
        assertThat(SmtpMailer.isPermanent(new MailSendException("Failed",
                new SMTPSendFailedException("DATA", 554, "5.7.1 Message rejected", null, null, null, null)))).isTrue();
        assertThat(SmtpMailer.isPermanent(new MailSendException("Connection refused"))).isFalse();
    }
}
