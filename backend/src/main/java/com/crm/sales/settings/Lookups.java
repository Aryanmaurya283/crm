package com.crm.sales.settings;

import com.crm.shared.web.ApiException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Validates references from records to the company's configurable lookups. */
@Component
public class Lookups {

    private final StageRepository stages;
    private final LeadSourceRepository sources;
    private final LostReasonRepository reasons;

    public Lookups(StageRepository stages, LeadSourceRepository sources, LostReasonRepository reasons) {
        this.stages = stages;
        this.sources = sources;
        this.reasons = reasons;
    }

    public List<PipelineStage> stages() {
        return stages.findAllByOrderByPositionAsc();
    }

    public PipelineStage stage(int id) {
        return stages.findById(id).orElseThrow(() -> ApiException.badRequest("UNKNOWN_STAGE", "That pipeline stage does not exist."));
    }

    /** Where new deals start: the first active open stage on the board. */
    public PipelineStage firstOpenStage() {
        return stages().stream()
                .filter(s -> s.isActive() && s.getKind() == StageKind.OPEN)
                .min(Comparator.comparingInt(PipelineStage::getPosition))
                .orElseThrow(() -> ApiException.conflict("NO_OPEN_STAGE", "The pipeline has no active open stage."));
    }

    /**
     * A record may keep a source that was deactivated after it was set, but a new or changed value
     * must be an active one.
     */
    public void checkSource(Integer current, Integer requested) {
        if (requested == null || Objects.equals(current, requested)) {
            return;
        }
        if (sources.findById(requested).filter(Choice::isActive).isEmpty()) {
            throw ApiException.badRequest("UNKNOWN_SOURCE", "That lead source does not exist or is turned off.");
        }
    }

    public void checkLostReason(Integer current, Integer requested) {
        if (requested == null || Objects.equals(current, requested)) {
            return;
        }
        if (reasons.findById(requested).filter(Choice::isActive).isEmpty()) {
            throw ApiException.badRequest("UNKNOWN_LOST_REASON", "That lost reason does not exist or is turned off.");
        }
    }
}
