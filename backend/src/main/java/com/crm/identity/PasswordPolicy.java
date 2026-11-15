package com.crm.identity;

import com.crm.shared.web.ApiException;
import java.nio.charset.StandardCharsets;

/**
 * Length is what makes a password strong (NIST SP 800-63B), so the rule is a minimum length rather
 * than forced symbols. The upper bound exists because bcrypt ignores everything after 72 bytes: a
 * longer password would silently be cut.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_BYTES = 72;

    private PasswordPolicy() {
    }

    public static void check(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Use at least " + MIN_LENGTH + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Use at most " + MAX_BYTES + " bytes.");
        }
        if (email != null && password.equalsIgnoreCase(email.trim())) {
            throw ApiException.badRequest("WEAK_PASSWORD", "The password cannot be your email address.");
        }
    }
}
