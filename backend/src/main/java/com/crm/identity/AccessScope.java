package com.crm.identity;

import com.crm.identity.security.CurrentUser;
import java.util.HashSet;
import java.util.Set;

/**
 * Whose records a user may see: everyone's (admin), their team's (manager) or only their own (rep).
 * Resolved once per request by {@link AccessScopes} and applied by every query that lists records.
 *
 * @param all     no owner restriction
 * @param userIds the owners whose records are visible when {@code all} is false
 */
public record AccessScope(boolean all, Set<Long> userIds) {

    public static AccessScope everyone() {
        return new AccessScope(true, Set.of());
    }

    public static AccessScope only(Set<Long> userIds) {
        return new AccessScope(false, Set.copyOf(userIds));
    }

    public boolean includes(long ownerId) {
        return all || userIds.contains(ownerId);
    }

    static AccessScope forManager(CurrentUser me, Iterable<Long> teamMemberIds) {
        Set<Long> ids = new HashSet<>();
        ids.add(me.id());
        teamMemberIds.forEach(ids::add);
        return only(ids);
    }
}
