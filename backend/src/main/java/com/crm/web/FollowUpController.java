package com.crm.web;

import com.crm.dto.FollowUpDto;
import com.crm.security.CurrentUser;
import com.crm.service.FollowUpService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/follow-ups")
public class FollowUpController {

    private final FollowUpService followUps;

    public FollowUpController(FollowUpService followUps) {
        this.followUps = followUps;
    }

    /** Open follow-ups. Admins may pass {@code userId}; marketing persons always get their own. */
    @GetMapping
    public List<FollowUpDto> open(@AuthenticationPrincipal CurrentUser me, @RequestParam(required = false) Long userId) {
        return followUps.open(me, userId);
    }

    @PatchMapping("/{id}/done")
    public FollowUpDto markDone(@AuthenticationPrincipal CurrentUser me, @PathVariable Long id) {
        return followUps.markDone(me, id);
    }
}
