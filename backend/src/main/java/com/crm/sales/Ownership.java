package com.crm.sales;

import com.crm.identity.AccessScope;
import com.crm.identity.Permission;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.web.ApiException;
import org.springframework.stereotype.Component;

/** Decides who may own a record. Shared by accounts, contacts, deals and tasks. */
@Component
public class Ownership {

    private final UserRepository users;

    public Ownership(UserRepository users) {
        this.users = users;
    }

    /**
     * The owner for a new or reassigned record: the caller by default. Giving a record to someone
     * else needs the reassign permission, and the new owner must be an active user the caller can
     * see (a manager can hand work only to their own team).
     */
    public long resolve(CurrentUser me, AccessScope scope, Long requested, Long current) {
        if (requested == null) {
            return current != null ? current : me.id();
        }
        if (requested.equals(current) || (current == null && requested == me.id())) {
            return requested;
        }
        if (!me.can(Permission.REASSIGN_RECORDS)) {
            throw ApiException.forbidden("You can only assign records to yourself.");
        }
        User owner = users.findById(requested).filter(u -> scope.includes(u.getId()))
                .orElseThrow(() -> ApiException.badRequest("INVALID_OWNER", "That user does not exist or is not in your team."));
        if (!owner.isActive()) {
            throw ApiException.badRequest("INVALID_OWNER", "Records cannot be assigned to a deactivated user.");
        }
        return owner.getId();
    }
}
