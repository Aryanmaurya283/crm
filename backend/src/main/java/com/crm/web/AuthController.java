package com.crm.web;

import com.crm.domain.EventType;
import com.crm.domain.User;
import com.crm.dto.Requests;
import com.crm.dto.UserDto;
import com.crm.live.EventService;
import com.crm.repo.UserRepository;
import com.crm.security.CurrentUser;
import com.crm.security.JwtService;
import com.crm.security.LoginAttemptLimiter;
import com.crm.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record LoginResponse(String token, UserDto user) {}

    private final UserRepository users;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final EventService events;
    private final LoginAttemptLimiter limiter;
    /** Checked when the email is unknown, so response time doesn't reveal which emails exist. */
    private final String dummyHash;

    public AuthController(UserRepository users, UserService userService, PasswordEncoder passwordEncoder,
                          JwtService jwtService, EventService events, LoginAttemptLimiter limiter) {
        this.users = users;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.events = events;
        this.limiter = limiter;
        this.dummyHash = passwordEncoder.encode("timing-equaliser");
    }

    @PostMapping("/login")
    @Transactional
    public LoginResponse login(@Valid @RequestBody Requests.Login req, HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        long wait = limiter.secondsUntilAllowed(req.email(), ip);
        if (wait > 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many failed attempts. Try again in " + ((wait + 59) / 60) + " minute(s).");
        }

        Optional<User> found = users.findByEmailIgnoreCase(req.email().trim());
        boolean passwordOk = passwordEncoder.matches(req.password(), found.map(User::getPasswordHash).orElse(dummyHash));
        if (found.isEmpty() || !passwordOk) {
            limiter.recordFailure(req.email(), ip);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Wrong email or password");
        }
        User user = found.get();
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Your account has been deactivated");
        }
        limiter.recordSuccess(req.email(), ip);
        if (!user.isAdmin()) {
            events.record(user, null, EventType.USER_LOGIN, "logged in");
        }
        return new LoginResponse(jwtService.issue(user), UserDto.of(user));
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public UserDto me(@AuthenticationPrincipal CurrentUser me) {
        return users.findById(me.id()).map(UserDto::of).orElseThrow(() -> ApiException.notFound("User"));
    }

    /** Changes your own password. Other sessions are logged out; this one gets a fresh token. */
    @PostMapping("/password")
    public LoginResponse changePassword(@AuthenticationPrincipal CurrentUser me,
                                        @Valid @RequestBody Requests.ChangePassword req) {
        User user = userService.changeOwnPassword(me.id(), req);
        return new LoginResponse(jwtService.issue(user), UserDto.of(user));
    }
}
