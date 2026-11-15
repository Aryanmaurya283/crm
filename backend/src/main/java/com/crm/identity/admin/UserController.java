package com.crm.identity.admin;

import com.crm.identity.UserView;
import com.crm.identity.admin.UserService.CreateUser;
import com.crm.identity.admin.UserService.UpdateUser;
import com.crm.identity.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService service;

    public UserController(UserService service) {
        this.service = service;
    }

    public record ResetPassword(@NotBlank String password) {}

    /** Admins see everyone, managers their team, reps themselves. */
    @GetMapping
    public List<UserView> list(@AuthenticationPrincipal CurrentUser me) {
        return service.list(me);
    }

    @GetMapping("/{id}")
    public UserView get(@AuthenticationPrincipal CurrentUser me, @PathVariable long id) {
        return service.get(me, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('MANAGE_USERS')")
    public UserView create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody CreateUser req) {
        return service.create(me, req);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('MANAGE_USERS')")
    public UserView update(@AuthenticationPrincipal CurrentUser me, @PathVariable long id, @Valid @RequestBody UpdateUser req) {
        return service.update(me, id, req);
    }

    @PostMapping("/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('MANAGE_USERS')")
    public void resetPassword(@AuthenticationPrincipal CurrentUser me, @PathVariable long id,
                              @Valid @RequestBody ResetPassword req) {
        service.resetPassword(me, id, req.password());
    }
}
