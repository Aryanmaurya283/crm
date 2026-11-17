package com.crm.live.email;

/** Delivers one email. Throws on failure so the outbox can retry later. */
public interface Mailer {

    void send(String to, String subject, String body);
}
