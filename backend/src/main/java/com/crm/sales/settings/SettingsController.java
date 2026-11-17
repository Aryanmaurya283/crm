package com.crm.sales.settings;

import com.crm.identity.security.CurrentUser;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import com.crm.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

/**
 * The company's own vocabulary: pipeline stages, lead sources and lost reasons. Everyone can read
 * them (forms need them); only admins change them. Nothing here is ever deleted, because deals and
 * reports refer to these rows by id: an option that is no longer wanted is deactivated instead.
 */
@RestController
@RequestMapping("/api/v1/settings")
@Transactional
public class SettingsController {

    private final StageRepository stages;
    private final LeadSourceRepository sources;
    private final LostReasonRepository reasons;
    private final EventLog events;

    public SettingsController(StageRepository stages, LeadSourceRepository sources, LostReasonRepository reasons,
                              EventLog events) {
        this.stages = stages;
        this.sources = sources;
        this.reasons = reasons;
        this.events = events;
    }

    public record StageView(int id, String name, StageKind kind, int position, int probability, boolean active) {
        static StageView of(PipelineStage s) {
            return new StageView(s.getId(), s.getName(), s.getKind(), s.getPosition(), s.getProbability(), s.isActive());
        }
    }

    public record ChoiceView(int id, String name, boolean active) {
        static ChoiceView of(Choice c) {
            return new ChoiceView(c.getId(), c.getName(), c.isActive());
        }
    }

    public record SettingsView(List<StageView> stages, List<ChoiceView> leadSources, List<ChoiceView> lostReasons) {}

    public record NewStage(@NotBlank @Size(max = 60) String name, @NotNull @Min(0) @Max(100) Integer probability) {}

    public record UpdateStage(@NotBlank @Size(max = 60) String name, @NotNull @Min(0) @Max(100) Integer probability,
                              boolean active) {}

    public record StageOrder(@NotEmpty List<Integer> stageIds) {}

    public record NewChoice(@NotBlank @Size(max = 80) String name) {}

    public record UpdateChoice(@NotBlank @Size(max = 80) String name, boolean active) {}

    @GetMapping
    @Transactional(readOnly = true)
    public SettingsView get() {
        return new SettingsView(
                stages.findAllByOrderByPositionAsc().stream().map(StageView::of).toList(),
                sources.findAllByOrderByPositionAscNameAsc().stream().map(ChoiceView::of).toList(),
                reasons.findAllByOrderByPositionAscNameAsc().stream().map(ChoiceView::of).toList());
    }

    /** Adds an open stage just before the closed (won / lost) stages. */
    @PostMapping("/stages")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public StageView addStage(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewStage req) {
        List<PipelineStage> all = stages.findAllByOrderByPositionAsc();
        checkStageName(all, req.name(), null);
        int position = all.stream().filter(s -> s.getKind() != StageKind.OPEN)
                .mapToInt(PipelineStage::getPosition).min().orElse(all.size());
        // The position constraint is deferred to commit, so shifting and inserting may overlap meanwhile
        all.stream().filter(s -> s.getPosition() >= position).forEach(s -> s.setPosition(s.getPosition() + 1));
        PipelineStage stage = stages.saveAndFlush(
                new PipelineStage(all.get(0).getPipelineId(), StageKind.OPEN, req.name(), position, req.probability()));
        audit(me, Map.of("stageAdded", stage.getName()));
        return StageView.of(stage);
    }

    @PutMapping("/stages/{id}")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public StageView updateStage(@AuthenticationPrincipal CurrentUser me, @PathVariable int id,
                                 @Valid @RequestBody UpdateStage req) {
        List<PipelineStage> all = stages.findAllByOrderByPositionAsc();
        PipelineStage stage = all.stream().filter(s -> s.getId() == id).findFirst()
                .orElseThrow(() -> ApiException.notFound("Stage"));
        checkStageName(all, req.name(), id);
        if (stage.isActive() && !req.active()) {
            if (stages.openDealsInStage(id) > 0) {
                throw ApiException.conflict("STAGE_IN_USE", "Move the open deals out of this stage before turning it off.");
            }
            long activeOfKind = all.stream().filter(s -> s.getKind() == stage.getKind() && s.isActive()).count();
            if (activeOfKind <= 1) {
                throw ApiException.conflict("LAST_STAGE_OF_KIND",
                        "The pipeline needs at least one active " + stage.getKind().name().toLowerCase() + " stage.");
            }
        }
        Changes changes = new Changes();
        stage.setName(changes.track("name", stage.getName(), req.name().trim()));
        stage.setProbability(changes.track("probability", stage.getProbability(), req.probability()));
        stage.setActive(changes.track("active", stage.isActive(), req.active()));
        if (!changes.isEmpty()) {
            audit(me, Map.of("stage", id, "changes", changes.asPayload().get("changes")));
        }
        return StageView.of(stage);
    }

    /** Reorders the board. Every stage must be listed once, open stages before closed ones. */
    @PutMapping("/stages/order")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public List<StageView> reorderStages(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody StageOrder req) {
        Map<Integer, PipelineStage> byId = new LinkedHashMap<>();
        stages.findAllByOrderByPositionAsc().forEach(s -> byId.put(s.getId(), s));
        if (req.stageIds().size() != byId.size() || !byId.keySet().equals(new HashSet<>(req.stageIds()))) {
            throw ApiException.badRequest("INVALID_ORDER", "List every stage exactly once.");
        }
        boolean seenClosed = false;
        for (int i = 0; i < req.stageIds().size(); i++) {
            PipelineStage stage = byId.get(req.stageIds().get(i));
            seenClosed |= stage.getKind() != StageKind.OPEN;
            if (seenClosed && stage.getKind() == StageKind.OPEN) {
                throw ApiException.badRequest("INVALID_ORDER", "Open stages must come before the won and lost stages.");
            }
            stage.setPosition(i);
        }
        audit(me, Map.of("stageOrder", req.stageIds()));
        return req.stageIds().stream().map(byId::get).map(StageView::of).toList();
    }

    @PostMapping("/lead-sources")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public ChoiceView addSource(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewChoice req) {
        if (sources.nameTaken(req.name().trim(), null)) {
            throw ApiException.conflict("NAME_TAKEN", "This lead source already exists.");
        }
        LeadSource source = sources.saveAndFlush(new LeadSource(req.name(), sources.maxPosition() + 1));
        audit(me, Map.of("leadSourceAdded", source.getName()));
        return ChoiceView.of(source);
    }

    @PutMapping("/lead-sources/{id}")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public ChoiceView updateSource(@AuthenticationPrincipal CurrentUser me, @PathVariable int id,
                                   @Valid @RequestBody UpdateChoice req) {
        LeadSource source = sources.findById(id).orElseThrow(() -> ApiException.notFound("Lead source"));
        if (sources.nameTaken(req.name().trim(), id)) {
            throw ApiException.conflict("NAME_TAKEN", "This lead source already exists.");
        }
        return updateChoice(me, "leadSource", source, req);
    }

    @PostMapping("/lost-reasons")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public ChoiceView addReason(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewChoice req) {
        if (reasons.nameTaken(req.name().trim(), null)) {
            throw ApiException.conflict("NAME_TAKEN", "This lost reason already exists.");
        }
        LostReason reason = reasons.saveAndFlush(new LostReason(req.name(), reasons.maxPosition() + 1));
        audit(me, Map.of("lostReasonAdded", reason.getName()));
        return ChoiceView.of(reason);
    }

    @PutMapping("/lost-reasons/{id}")
    @PreAuthorize("hasAuthority('MANAGE_SETTINGS')")
    public ChoiceView updateReason(@AuthenticationPrincipal CurrentUser me, @PathVariable int id,
                                   @Valid @RequestBody UpdateChoice req) {
        LostReason reason = reasons.findById(id).orElseThrow(() -> ApiException.notFound("Lost reason"));
        if (reasons.nameTaken(req.name().trim(), id)) {
            throw ApiException.conflict("NAME_TAKEN", "This lost reason already exists.");
        }
        return updateChoice(me, "lostReason", reason, req);
    }

    private ChoiceView updateChoice(CurrentUser me, String what, Choice choice, UpdateChoice req) {
        Changes changes = new Changes();
        choice.setName(changes.track("name", choice.getName(), req.name().trim()));
        choice.setActive(changes.track("active", choice.isActive(), req.active()));
        if (!changes.isEmpty()) {
            audit(me, Map.of(what, choice.getId(), "changes", changes.asPayload().get("changes")));
        }
        return ChoiceView.of(choice);
    }

    private static void checkStageName(List<PipelineStage> all, String name, Integer excludeId) {
        boolean taken = all.stream().anyMatch(s -> !s.getId().equals(excludeId) && s.getName().equalsIgnoreCase(name.trim()));
        if (taken) {
            throw ApiException.conflict("NAME_TAKEN", "A stage with this name already exists.");
        }
    }

    private void audit(CurrentUser me, Map<String, ?> payload) {
        events.record(EventType.SETTINGS_UPDATED, EntityType.TENANT, (long) TenantContext.require(), me.id(), payload);
    }
}
