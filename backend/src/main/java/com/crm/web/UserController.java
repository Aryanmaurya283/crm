package com.crm.web;

import com.crm.dto.Requests;
import com.crm.dto.UserDto;
import com.crm.security.CurrentUser;
import com.crm.service.UserService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Admin-only (see SecurityConfig). */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    @GetMapping
    public List<UserDto> list() {
        return users.list();
    }

    @GetMapping("/{id}")
    public UserDto get(@PathVariable Long id) {
        return users.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserDto create(@Valid @RequestBody Requests.CreateUser req) {
        return users.create(req);
    }

    @PutMapping("/{id}")
    public UserDto update(@PathVariable Long id, @Valid @RequestBody Requests.UpdateUser req,
                          @AuthenticationPrincipal CurrentUser me) {
        return users.update(id, req, me.id());
    }
}
