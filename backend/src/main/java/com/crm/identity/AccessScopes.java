package com.crm.identity;

import com.crm.identity.security.CurrentUser;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class AccessScopes {

    private final TeamRepository teams;
    private final UserRepository users;

    public AccessScopes(TeamRepository teams, UserRepository users) {
        this.teams = teams;
        this.users = users;
    }

    public AccessScope of(CurrentUser me) {
        if (me.can(Permission.VIEW_ALL_RECORDS)) {
            return AccessScope.everyone();
        }
        if (me.can(Permission.VIEW_TEAM_RECORDS)) {
            List<Long> managed = teams.findByManagerId(me.id()).stream().map(Team::getId).toList();
            return AccessScope.forManager(me, managed.isEmpty() ? List.of() : users.idsInTeams(managed));
        }
        return AccessScope.only(Set.of(me.id()));
    }
}
