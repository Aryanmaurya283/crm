package com.crm.identity.admin;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.PasswordPolicy;
import com.crm.identity.Role;
import com.crm.identity.TeamRepository;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.UserView;
import com.crm.identity.auth.RefreshTokenStore;
import com.crm.identity.security.CurrentUser;
import com.crm.identity.security.UserStatusCache;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.AfterCommit;
import com.crm.shared.web.ApiException;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class UserService {

    private final UserRepository users;
    private final TeamRepository teams;
    private final AccessScopes scopes;
    private final PasswordEncoder encoder;
    private final RefreshTokenStore sessions;
    private final UserStatusCache statuses;
    private final EventLog events;

    public UserService(UserRepository users, TeamRepository teams, AccessScopes scopes, PasswordEncoder encoder,
                       RefreshTokenStore sessions, UserStatusCache statuses, EventLog events) {
        this.users = users;
        this.teams = teams;
        this.scopes = scopes;
        this.encoder = encoder;
        this.sessions = sessions;
        this.statuses = statuses;
        this.events = events;
    }

    public record CreateUser(@NotBlank @Size(max = 120) String name,
                             @NotBlank @Email @Size(max = 254) String email,
                             @NotNull Role role,
                             Long teamId,
                             @Size(max = 32) String phone,
                             @NotBlank String password) {}

    /** Full replacement of the editable fields; {@code version} must match the copy the client edited. */
    public record UpdateUser(@NotNull Integer version,
                             @NotBlank @Size(max = 120) String name,
                             @NotNull Role role,
                             Long teamId,
                             @Size(max = 32) String phone,
                             boolean active) {}

    @Transactional(readOnly = true)
    public List<UserView> list(CurrentUser me) {
        AccessScope scope = scopes.of(me);
        return users.findAllByOrderByNameAsc().stream()
                .filter(u -> scope.includes(u.getId()))
                .map(UserView::of)
                .toList();
    }

    @Transactional(readOnly = true)
    public UserView get(CurrentUser me, long id) {
        return UserView.of(visible(me, id));
    }

    public UserView create(CurrentUser me, CreateUser req) {
        if (users.emailTaken(req.email())) {
            throw ApiException.conflict("EMAIL_TAKEN", "A user with this email already exists.");
        }
        PasswordPolicy.check(req.password(), req.email());
        requireTeam(req.teamId());
        User user = new User(req.name().trim(), req.email(), req.role(), encoder.encode(req.password()));
        user.setTeamId(req.teamId());
        user.setPhone(blankToNull(req.phone()));
        users.saveAndFlush(user);
        events.record(EventType.USER_CREATED, EntityType.USER, user.getId(), me.id(),
                Map.of("name", user.getName(), "email", user.getEmail(), "role", user.getRole().name()));
        return UserView.of(user);
    }

    public UserView update(CurrentUser me, long id, UpdateUser req) {
        User user = visible(me, id);
        if (user.getVersion() != req.version()) {
            throw ApiException.staleVersion();
        }
        boolean demotesAdmin = user.isActive() && user.getRole() == Role.ADMIN && (req.role() != Role.ADMIN || !req.active());
        if (me.id() == id && demotesAdmin) {
            throw ApiException.conflict("SELF_LOCKOUT", "You cannot remove your own admin access.");
        }
        if (me.id() == id && !req.active()) {
            throw ApiException.conflict("SELF_LOCKOUT", "You cannot deactivate your own account.");
        }
        if (demotesAdmin && users.lockActiveByRole(Role.ADMIN).size() <= 1) {
            throw ApiException.conflict("LAST_ADMIN", "The company must keep at least one active admin.");
        }
        requireTeam(req.teamId());

        Changes changes = new Changes();
        user.setName(changes.track("name", user.getName(), req.name().trim()));
        user.setRole(changes.track("role", user.getRole(), req.role()));
        user.setTeamId(changes.track("teamId", user.getTeamId(), req.teamId()));
        user.setPhone(changes.track("phone", user.getPhone(), blankToNull(req.phone())));
        boolean wasActive = user.isActive();
        user.setActive(changes.track("active", wasActive, req.active()));
        if (changes.isEmpty()) {
            return UserView.of(user);
        }
        if (wasActive && !req.active()) {
            // A deactivated user is logged out everywhere immediately
            user.revokeTokens();
            sessions.revokeAll(id);
        }
        users.flush();

        events.record(EventType.USER_UPDATED, EntityType.USER, id, me.id(), changes.asPayload());
        if (changes.has("active")) {
            events.record(req.active() ? EventType.USER_REACTIVATED : EventType.USER_DEACTIVATED, EntityType.USER, id, me.id(), null);
        }
        AfterCommit.run(() -> statuses.evict(id));
        return UserView.of(user);
    }

    /** An admin sets a new password for someone (e.g. they forgot theirs); all their sessions end. */
    public void resetPassword(CurrentUser me, long id, String password) {
        User user = visible(me, id);
        PasswordPolicy.check(password, user.getEmail());
        user.changePassword(encoder.encode(password));
        sessions.revokeAll(id);
        events.record(EventType.PASSWORD_CHANGED, EntityType.USER, id, me.id(), Map.of("reset", true));
        AfterCommit.run(() -> statuses.evict(id));
    }

    /** Users outside the caller's scope are reported as not found, so their existence is not revealed. */
    private User visible(CurrentUser me, long id) {
        return users.findById(id)
                .filter(u -> scopes.of(me).includes(u.getId()))
                .orElseThrow(() -> ApiException.notFound("User"));
    }

    private void requireTeam(Long teamId) {
        if (teamId != null && !teams.existsById(teamId)) {
            throw ApiException.badRequest("UNKNOWN_TEAM", "That team does not exist.");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
