package com.crm.web;

import com.crm.domain.Role;
import com.crm.domain.Stage;
import com.crm.repo.ClientRepository;
import com.crm.repo.UserRepository;
import com.crm.security.CurrentUser;
import com.crm.service.ClientService;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Quick search behind the Ctrl+K palette: a few best matches, not a full listing. */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    public record ClientHit(Long id, String name, String company, Stage stage, String ownerName) {}

    public record PersonHit(Long id, String name, String email, Role role) {}

    public record Results(List<ClientHit> clients, List<PersonHit> people) {}

    private final ClientRepository clients;
    private final UserRepository users;

    public SearchController(ClientRepository clients, UserRepository users) {
        this.clients = clients;
        this.users = users;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Results search(@AuthenticationPrincipal CurrentUser me, @RequestParam String q) {
        if (q.isBlank()) {
            return new Results(List.of(), List.of());
        }
        String pattern = ClientService.likePattern(q);
        List<ClientHit> clientHits = clients
                .search(me.isAdmin() ? null : me.id(), null, null, pattern, PageRequest.of(0, 8)).stream()
                .map(c -> new ClientHit(c.getId(), c.getName(), c.getCompany(), c.getStage(), c.getOwner().getName()))
                .toList();
        // Only admins can open other people's pages, so only they get people results
        List<PersonHit> people = !me.isAdmin() ? List.of() : users.search(pattern, PageRequest.of(0, 5)).stream()
                .map(u -> new PersonHit(u.getId(), u.getName(), u.getEmail(), u.getRole()))
                .toList();
        return new Results(clientHits, people);
    }
}
