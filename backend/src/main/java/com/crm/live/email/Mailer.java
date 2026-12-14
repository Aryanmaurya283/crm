package com.crm.live.email;

/**
 * Delivers one email. Throws on failure: {@link PermanentFailure} when retrying cannot help (the
 * address does not exist), anything else for problems that may pass (server down, timeout), which
 * the outbox retries later.
 */
public interface Mailer {

    void send(String to, String subject, String body);

    /** The mail server refused the message for good, e.g. "550 5.1.1 user unknown". */
    class PermanentFailure extends RuntimeException {
        public PermanentFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
