package com.crm.identity.admin;

import com.crm.identity.Role;
import com.crm.identity.Team;
import com.crm.identity.TeamRepository;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/teams")
@Transactional
public class TeamController {

    private final TeamRepository teams;
    private final UserRepository users;
    private final EventLog events;

    public TeamController(TeamRepository teams, UserRepository users, EventLog events) {
        this.teams = teams;
        this.users = users;
        this.events = events;
    }

    public record TeamRequest(@NotBlank @Size(max = 80) String name, Long managerId) {}

    public record TeamView(long id, String name, Long managerId) {
        static TeamView of(Team t) {
            return new TeamView(t.getId(), t.getName(), t.getManagerId());
        }
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<TeamView> list() {
        return teams.findAllByOrderByNameAsc().stream().map(TeamView::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('MANAGE_TEAMS')")
    public TeamView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody TeamRequest req) {
        checkName(req.name(), null);
        checkManager(req.managerId());
        Team team = teams.saveAndFlush(new Team(req.name(), req.managerId()));
        events.record(EventType.TEAM_CREATED, EntityType.TEAM, team.getId(), me.id(), Map.of("name", team.getName()));
        return TeamView.of(team);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('MANAGE_TEAMS')")
    public TeamView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody TeamRequest req) {
        Team team = teams.findById(id).orElseThrow(() -> ApiException.notFound("Team"));
        checkName(req.name(), id);
        checkManager(req.managerId());
        Changes changes = new Changes();
        team.setName(changes.track("name", team.getName(), req.name().trim()));
        team.setManagerId(changes.track("managerId", team.getManagerId(), req.managerId()));
        if (!changes.isEmpty()) {
            events.record(EventType.TEAM_UPDATED, EntityType.TEAM, id, me.id(), changes.asPayload());
        }
        return TeamView.of(team);
    }

    private void checkName(String name, Long excludeId) {
        if (teams.nameTaken(name.trim(), excludeId)) {
            throw ApiException.conflict("TEAM_NAME_TAKEN", "A team with this name already exists.");
        }
    }

    /** A team is led by an active manager (or admin) of the same company. */
    private void checkManager(Long managerId) {
        if (managerId == null) {
            return;
        }
        User manager = users.findById(managerId)
                .orElseThrow(() -> ApiException.badRequest("INVALID_MANAGER", "That manager does not exist."));
        if (!manager.isActive() || manager.getRole() == Role.REP) {
            throw ApiException.badRequest("INVALID_MANAGER", "A team must be led by an active manager or admin.");
        }
    }
}
