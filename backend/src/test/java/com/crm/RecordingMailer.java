package com.crm;

import com.crm.live.email.Mailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Stands in for the SMTP server in tests: records what would have been sent, and can be told to fail. */
public class RecordingMailer implements Mailer {

    public record Sent(String to, String subject, String body) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private volatile RuntimeException failure;

    @Override
    public void send(String to, String subject, String body) {
        if (failure != null) {
            throw failure;
        }
        sent.add(new Sent(to, subject, body));
    }

    public List<Sent> sent() {
        return sent;
    }

    /** Every send fails with this until reset ({@code null} = deliver normally). */
    public void failWith(RuntimeException e) {
        failure = e;
    }

    public void reset() {
        sent.clear();
        failure = null;
    }

    @TestConfiguration
    public static class Config {
        @Bean
        @Primary
        RecordingMailer recordingMailer() {
            return new RecordingMailer();
        }
    }
}
