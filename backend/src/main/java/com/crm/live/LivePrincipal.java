package com.crm.live;

import com.crm.identity.security.CurrentUser;
import java.security.Principal;

/**
 * The user behind a WebSocket connection. Its name is the user id, which is what per-user
 * destinations ({@code /user/queue/feed}) are addressed by. {@code tokenVersion} is remembered so a
 * connection stops receiving anything once the user is logged out everywhere or deactivated.
 */
record LivePrincipal(CurrentUser user, int tokenVersion) implements Principal {

    @Override
    public String getName() {
        return String.valueOf(user.id());
    }
}
