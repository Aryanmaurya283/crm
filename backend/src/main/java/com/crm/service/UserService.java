package com.crm.service;

import com.crm.domain.Role;
import com.crm.domain.User;
import com.crm.dto.Requests;
import com.crm.dto.UserDto;
import com.crm.repo.UserRepository;
import com.crm.web.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public List<UserDto> list() {
        return users.findAllByOrderByRoleAscNameAsc().stream().map(UserDto::of).toList();
    }

    @Transactional(readOnly = true)
    public UserDto get(Long id) {
        return UserDto.of(find(id));
    }

    @Transactional
    public UserDto create(Requests.CreateUser req) {
        if (users.existsByEmailIgnoreCase(req.email())) {
            throw new ApiException(HttpStatus.CONFLICT, "A user with this email already exists");
        }
        User user = new User();
        user.setName(req.name().trim());
        user.setEmail(req.email().trim().toLowerCase());
        user.changePassword(passwordEncoder.encode(req.password()));
        user.setPhone(blankToNull(req.phone()));
        user.setRole(req.role() == null ? Role.MARKETING : req.role());
        return UserDto.of(users.save(user));
    }

    @Transactional
    public UserDto update(Long id, Requests.UpdateUser req, Long currentUserId) {
        User user = find(id);
        String email = req.email().trim().toLowerCase();
        if (!email.equalsIgnoreCase(user.getEmail()) && users.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "A user with this email already exists");
        }
        if (!req.active() && id.equals(currentUserId)) {
            throw ApiException.badRequest("You cannot deactivate your own account");
        }
        user.setName(req.name().trim());
        user.setEmail(email);
        user.setPhone(blankToNull(req.phone()));
        user.setActive(req.active());
        if (req.password() != null && !req.password().isBlank()) {
            if (req.password().length() < 6) {
                throw ApiException.badRequest("Password must be at least 6 characters");
            }
            user.changePassword(passwordEncoder.encode(req.password()));
        }
        return UserDto.of(user);
    }

    /** Changes the caller's own password after checking the current one. */
    @Transactional
    public User changeOwnPassword(Long userId, Requests.ChangePassword req) {
        User user = find(userId);
        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw ApiException.badRequest("Current password is incorrect");
        }
        user.changePassword(passwordEncoder.encode(req.newPassword()));
        return user;
    }

    User find(Long id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
