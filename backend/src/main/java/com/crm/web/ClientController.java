package com.crm.web;

import com.crm.domain.LeadSource;
import com.crm.domain.Stage;
import com.crm.dto.ActivityDto;
import com.crm.dto.ClientDto;
import com.crm.dto.EventDto;
import com.crm.dto.FollowUpDto;
import com.crm.dto.Requests;
import com.crm.security.CurrentUser;
import com.crm.service.ActivityService;
import com.crm.service.ClientService;
import com.crm.service.FollowUpService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/clients")
public class ClientController {

    private final ClientService clients;
    private final ActivityService activities;
    private final FollowUpService followUps;

    public ClientController(ClientService clients, ActivityService activities, FollowUpService followUps) {
        this.clients = clients;
        this.activities = activities;
        this.followUps = followUps;
    }

    @GetMapping
    public List<ClientDto> search(@AuthenticationPrincipal CurrentUser me,
                                  @RequestParam(required = false) Long ownerId,
                                  @RequestParam(required = false) Stage stage,
                                  @RequestParam(required = false) LeadSource source,
                                  @RequestParam(required = false) String q) {
        return clients.search(me, ownerId, stage, source, q);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ClientDto create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody Requests.SaveClient req) {
        return clients.create(me, req);
    }

    @GetMapping("/{id}")
    public ClientDto get(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id) {
        return clients.get(me, id);
    }

    @PutMapping("/{id}")
    public ClientDto update(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id,
                            @Valid @RequestBody Requests.SaveClient req) {
        return clients.update(me, id, req);
    }

    @PatchMapping("/{id}/stage")
    public ClientDto changeStage(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id,
                                 @Valid @RequestBody Requests.ChangeStage req) {
        return clients.changeStage(me, id, req);
    }

    @PatchMapping("/{id}/owner")
    public ClientDto reassign(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id,
                              @Valid @RequestBody Requests.Reassign req) {
        if (!me.isAdmin()) {
            throw ApiException.forbidden();
        }
        return clients.reassign(me, id, req.ownerId());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id) {
        if (!me.isAdmin()) {
            throw ApiException.forbidden();
        }
        clients.delete(me, id);
    }

    @GetMapping("/{id}/timeline")
    public List<EventDto> timeline(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id) {
        return clients.timeline(me, id);
    }

    @GetMapping("/{id}/activities")
    public List<ActivityDto> activities(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id) {
        return activities.forClient(me, id);
    }

    @PostMapping("/{id}/activities")
    @ResponseStatus(HttpStatus.CREATED)
    public ActivityDto logActivity(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id,
                                   @Valid @RequestBody Requests.LogActivity req) {
        return activities.log(me, id, req);
    }

    @GetMapping("/{id}/follow-ups")
    public List<FollowUpDto> followUps(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id) {
        return followUps.forClient(me, id);
    }

    @PostMapping("/{id}/follow-ups")
    @ResponseStatus(HttpStatus.CREATED)
    public FollowUpDto createFollowUp(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id,
                                      @Valid @RequestBody Requests.CreateFollowUp req) {
        return followUps.create(me, id, req);
    }
}
