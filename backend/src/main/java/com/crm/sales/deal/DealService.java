package com.crm.sales.deal;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.CurrentTenant;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.Ownership;
import com.crm.sales.RecordLifecycle;
import com.crm.sales.Records;
import com.crm.sales.SalesRecord;
import com.crm.sales.account.AccountService;
import com.crm.sales.contact.Contact;
import com.crm.sales.settings.Lookups;
import com.crm.sales.settings.PipelineStage;
import com.crm.sales.settings.StageKind;
import com.crm.shared.Text;
import com.crm.shared.events.Changes;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.persistence.JpqlQuery;
import com.crm.shared.web.ApiException;
import com.crm.shared.web.CursorPage;
import com.crm.shared.web.CursorPage.Cursor;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class DealService {

    private final DealRepository deals;
    private final DealStageChangeRepository stageChanges;
    private final AccountService accountService;
    private final Records records;
    private final AccessScopes scopes;
    private final Ownership ownership;
    private final Lookups lookups;
    private final CurrentTenant tenant;
    private final EventLog events;
    private final ApplicationEventPublisher publisher;
    private final EntityManager em;

    public DealService(DealRepository deals, DealStageChangeRepository stageChanges, AccountService accountService,
                       Records records, AccessScopes scopes, Ownership ownership, Lookups lookups, CurrentTenant tenant,
                       EventLog events, ApplicationEventPublisher publisher, EntityManager em) {
        this.deals = deals;
        this.stageChanges = stageChanges;
        this.accountService = accountService;
        this.records = records;
        this.scopes = scopes;
        this.ownership = ownership;
        this.lookups = lookups;
        this.tenant = tenant;
        this.events = events;
        this.publisher = publisher;
        this.em = em;
    }

    /**
     * The editable fields. The stage is changed only through {@link #move}, because a move has
     * rules (a lost reason, client status) and its own history.
     */
    public record DealInput(Integer version,
                            @NotBlank @Size(max = 200) String title,
                            @NotNull @PositiveOrZero Long amountMinor,
                            Long accountId,
                            Long contactId,
                            Integer stageId,
                            Integer sourceId,
                            Long ownerId,
                            LocalDate expectedClose) {}

    public record Move(@NotNull Integer version, @NotNull Integer stageId, Integer lostReasonId,
                       @Size(max = 500) String lostNote) {}

    public record ListFilter(String q, Integer stageId, StageKind status, Long ownerId, Long accountId, Long contactId,
                             boolean deleted, String cursor, Integer limit) {}

    /** Per stage: how many deals and how much money, for the board's column headers. */
    public record StageTotal(int stageId, long count, long amountMinor) {}

    public record StageChangeView(Integer fromStageId, int toStageId, long changedBy, Instant changedAt) {}

    @Transactional(readOnly = true)
    public CursorPage<DealView> list(CurrentUser me, ListFilter f) {
        AccessScope scope = scopes.of(me);
        Map<Integer, PipelineStage> stages = stagesById();
        int size = CursorPage.size(f.limit());
        JpqlQuery query = new JpqlQuery("select d from Deal d")
                .where(f.deleted() ? "d.deletedAt is not null" : "d.deletedAt is null")
                .whereIfPresent(f.stageId(), "d.stageId = :stageId", "stageId")
                .whereIfPresent(f.ownerId(), "d.ownerId = :ownerId", "ownerId")
                .whereIfPresent(f.accountId(), "d.accountId = :accountId", "accountId")
                .whereIfPresent(f.contactId(), "d.contactId = :contactId", "contactId");
        if (!scope.all()) {
            query.where("d.ownerId in :scope", "scope", scope.userIds());
        }
        if (f.status() != null) {
            List<Integer> ids = stages.values().stream().filter(s -> s.getKind() == f.status()).map(PipelineStage::getId).toList();
            query.where("d.stageId in :statusStages", "statusStages", ids);
        }
        if (Text.clean(f.q()) != null) {
            query.where("lower(d.title) like :q escape '!'", "q", JpqlQuery.contains(f.q()));
        }
        Cursor after = Cursor.decode(f.cursor());
        if (after != null) {
            query.where("(d.updatedAt < :at or (d.updatedAt = :at and d.id < :id))", "at", after.at()).param("id", after.id());
        }
        List<Deal> rows = query.fetch(em, Deal.class, "d.updatedAt desc, d.id desc", size + 1);
        Function<Deal, DealView> view = viewer(rows, stages);
        return CursorPage.of(rows, size, d -> new Cursor(d.getUpdatedAt(), d.getId()), view);
    }

    /**
     * Totals per stage across the caller's scope. Open stages count every live deal; the won and
     * lost columns count only deals closed since {@code closedSince}, or they would grow forever.
     */
    @Transactional(readOnly = true)
    public List<StageTotal> board(CurrentUser me, Long ownerId, Instant closedSince) {
        AccessScope scope = scopes.of(me);
        StringBuilder jpql = new StringBuilder("""
                select d.stageId, count(d), coalesce(sum(d.amountMinor), 0) from Deal d
                where d.deletedAt is null and (d.closedAt is null or d.closedAt >= :since)
                """);
        if (!scope.all()) {
            jpql.append(" and d.ownerId in :scope");
        }
        if (ownerId != null) {
            jpql.append(" and d.ownerId = :ownerId");
        }
        jpql.append(" group by d.stageId");
        var query = em.createQuery(jpql.toString(), Object[].class).setParameter("since", closedSince);
        if (!scope.all()) {
            query.setParameter("scope", scope.userIds());
        }
        if (ownerId != null) {
            query.setParameter("ownerId", ownerId);
        }
        Map<Integer, Object[]> byStage = query.getResultList().stream().collect(Collectors.toMap(r -> (Integer) r[0], r -> r));
        List<StageTotal> totals = new ArrayList<>();
        for (PipelineStage s : lookups.stages()) {
            Object[] row = byStage.get(s.getId());
            if (s.isActive() || row != null) {
                totals.add(row == null ? new StageTotal(s.getId(), 0, 0)
                        : new StageTotal(s.getId(), (Long) row[1], ((Number) row[2]).longValue()));
            }
        }
        return totals;
    }

    @Transactional(readOnly = true)
    public DealView get(CurrentUser me, long id) {
        Deal deal = records.deal(scopes.of(me), id);
        return viewer(List.of(deal), stagesById()).apply(deal);
    }

    @Transactional(readOnly = true)
    public List<StageChangeView> history(CurrentUser me, long id) {
        records.deal(scopes.of(me), id);
        return stageChanges.findByDealIdOrderByChangedAtAscIdAsc(id).stream()
                .map(c -> new StageChangeView(c.getFromStageId(), c.getToStageId(), c.getChangedBy(), c.getChangedAt()))
                .toList();
    }

    /** New deals start in an open stage (the first one unless another is chosen). */
    public DealView create(CurrentUser me, DealInput in) {
        AccessScope scope = scopes.of(me);
        long owner = ownership.resolve(me, scope, in.ownerId(), null);
        Party party = party(scope, in.accountId(), in.contactId(), null);
        PipelineStage stage = in.stageId() == null ? lookups.firstOpenStage() : lookups.stage(in.stageId());
        if (stage.getKind() != StageKind.OPEN || !stage.isActive()) {
            throw ApiException.badRequest("INVALID_STAGE", "New deals start in an active open stage. Create it, then mark it won or lost.");
        }
        lookups.checkSource(null, in.sourceId());

        Deal deal = new Deal(in.title().trim(), tenant.get().getCurrency(), stage.getId(), owner, me.id());
        deal.setAccountId(party.accountId());
        deal.setContactId(party.contactId());
        deal.setAmountMinor(in.amountMinor());
        deal.setSourceId(in.sourceId());
        deal.setExpectedClose(in.expectedClose());
        deals.saveAndFlush(deal);
        stageChanges.save(new DealStageChange(deal.getId(), null, stage.getId(), me.id(), deal.getCreatedAt()));
        events.record(EventType.DEAL_CREATED, EntityType.DEAL, deal.getId(), me.id(), Map.of(
                "title", deal.getTitle(), "amountMinor", deal.getAmountMinor(), "stageId", stage.getId(), "ownerId", owner));
        return viewer(List.of(deal), stagesById()).apply(deal);
    }

    public DealView update(CurrentUser me, long id, DealInput in) {
        AccessScope scope = scopes.of(me);
        Deal deal = records.deal(scope, id);
        deal.checkVersion(in.version());
        if (in.stageId() != null && in.stageId() != deal.getStageId()) {
            throw ApiException.badRequest("USE_MOVE", "Change the stage with POST /deals/{id}/stage.");
        }
        long owner = ownership.resolve(me, scope, in.ownerId(), deal.getOwnerId());
        Party party = party(scope, in.accountId(), in.contactId(), deal);
        lookups.checkSource(deal.getSourceId(), in.sourceId());

        Changes changes = new Changes();
        Long previousAccount = deal.getAccountId();
        deal.setTitle(changes.track("title", deal.getTitle(), in.title().trim()));
        deal.setAmountMinor(changes.track("amountMinor", deal.getAmountMinor(), in.amountMinor()));
        deal.setAccountId(changes.track("accountId", deal.getAccountId(), party.accountId()));
        deal.setContactId(changes.track("contactId", deal.getContactId(), party.contactId()));
        deal.setSourceId(changes.track("sourceId", deal.getSourceId(), in.sourceId()));
        deal.setExpectedClose(changes.track("expectedClose", deal.getExpectedClose(), in.expectedClose()));
        long previousOwner = deal.getOwnerId();
        deal.setOwnerId(changes.track("ownerId", previousOwner, owner));
        if (changes.isEmpty()) {
            return viewer(List.of(deal), stagesById()).apply(deal);
        }
        deals.flush();
        if (deal.isWon() && !Objects.equals(previousAccount, deal.getAccountId())) {
            accountService.refreshCustomerSince(previousAccount);
            accountService.refreshCustomerSince(deal.getAccountId());
        }
        events.record(EventType.DEAL_UPDATED, EntityType.DEAL, id, me.id(), changes.asPayload());
        if (previousOwner != owner) {
            events.record(EventType.DEAL_REASSIGNED, EntityType.DEAL, id, me.id(), Map.of("from", previousOwner, "to", owner));
        }
        return viewer(List.of(deal), stagesById()).apply(deal);
    }

    /**
     * Moves a deal to another stage. Winning closes it, credits the owner and makes its account a
     * client; losing needs a reason; moving a closed deal back to an open stage reopens it and
     * undoes all of that. Every move is kept in {@code deal_stage_changes}.
     */
    public DealView move(CurrentUser me, long id, Move req) {
        Deal deal = records.deal(scopes.of(me), id);
        deal.checkVersion(req.version());
        if (req.stageId() == deal.getStageId()) {
            return viewer(List.of(deal), stagesById()).apply(deal);
        }
        PipelineStage from = lookups.stage(deal.getStageId());
        PipelineStage to = lookups.stage(req.stageId());
        if (!to.isActive()) {
            throw ApiException.badRequest("INVALID_STAGE", "That stage is turned off.");
        }
        Instant now = SalesRecord.now();
        boolean wasWon = deal.isWon();
        boolean wasClosed = deal.isClosed();
        Map<String, Object> details = new HashMap<>(Map.of("from", from.getId(), "to", to.getId()));

        switch (to.getKind()) {
            case WON -> deal.markWon(now);
            case LOST -> {
                if (req.lostReasonId() == null) {
                    throw ApiException.badRequest("LOST_REASON_REQUIRED", "Choose why the deal was lost.");
                }
                lookups.checkLostReason(null, req.lostReasonId());
                deal.markLost(now, req.lostReasonId(), Text.clean(req.lostNote()));
                details.put("lostReasonId", req.lostReasonId());
            }
            case OPEN -> deal.reopen();
        }
        deal.moveTo(to.getId(), now);
        deals.flush();
        stageChanges.save(new DealStageChange(id, from.getId(), to.getId(), me.id(), now));
        if (wasWon || deal.isWon()) {
            accountService.refreshCustomerSince(deal.getAccountId());
        }

        events.record(EventType.DEAL_STAGE_CHANGED, EntityType.DEAL, id, me.id(), details);
        if (to.getKind() == StageKind.WON) {
            events.record(EventType.DEAL_WON, EntityType.DEAL, id, me.id(),
                    Map.of("amountMinor", deal.getAmountMinor(), "currency", deal.getCurrency(), "closedBy", deal.getClosedBy()));
        } else if (to.getKind() == StageKind.LOST) {
            events.record(EventType.DEAL_LOST, EntityType.DEAL, id, me.id(), Map.of("lostReasonId", req.lostReasonId()));
        } else if (wasClosed) {
            events.record(EventType.DEAL_REOPENED, EntityType.DEAL, id, me.id(), null);
        }
        return viewer(List.of(deal), stagesById()).apply(deal);
    }

    public void delete(CurrentUser me, long id) {
        Deal deal = records.deal(scopes.of(me), id);
        deal.delete();
        deals.flush();
        if (deal.isWon()) {
            accountService.refreshCustomerSince(deal.getAccountId());
        }
        events.record(EventType.DEAL_DELETED, EntityType.DEAL, id, me.id(), Map.of("title", deal.getTitle()));
        publisher.publishEvent(new RecordLifecycle.Deleted(EntityType.DEAL, id, deal.getDeletedAt()));
    }

    public DealView restore(CurrentUser me, long id) {
        Deal deal = records.includingDeleted(scopes.of(me), deals.findById(id), "Deal");
        if (deal.isDeleted()) {
            Instant deletedAt = deal.getDeletedAt();
            deal.restore();
            deals.flush();
            if (deal.isWon()) {
                accountService.refreshCustomerSince(deal.getAccountId());
            }
            events.record(EventType.DEAL_RESTORED, EntityType.DEAL, id, me.id(), null);
            publisher.publishEvent(new RecordLifecycle.Restored(EntityType.DEAL, id, deletedAt));
        }
        return viewer(List.of(deal), stagesById()).apply(deal);
    }

    private record Party(Long accountId, Long contactId) {}

    /**
     * Who the deal is with: an account, a contact, or both. A contact implies their company. An
     * existing deal may keep links to records deleted since; new links must be live and visible.
     */
    private Party party(AccessScope scope, Long accountId, Long contactId, Deal existing) {
        Long account = accountId;
        if (contactId != null && (existing == null || !contactId.equals(existing.getContactId()))) {
            Contact contact = records.linkableContact(scope, contactId);
            if (contact.getAccountId() != null) {
                if (account != null && !account.equals(contact.getAccountId())) {
                    throw ApiException.badRequest("LINK_MISMATCH", "The contact works at a different account.");
                }
                account = contact.getAccountId();
            }
        }
        if (accountId != null && (existing == null || !accountId.equals(existing.getAccountId()))) {
            records.linkableAccount(scope, accountId);
        }
        if (account == null && contactId == null) {
            throw ApiException.badRequest("PARTY_REQUIRED", "A deal needs an account, a contact, or both.");
        }
        return new Party(account, contactId);
    }

    private Map<Integer, PipelineStage> stagesById() {
        return lookups.stages().stream().collect(Collectors.toMap(PipelineStage::getId, s -> s));
    }

    private Function<Deal, DealView> viewer(List<Deal> rows, Map<Integer, PipelineStage> stages) {
        Map<Long, String> accountNames = records.accountNames(rows.stream().map(Deal::getAccountId).toList());
        Map<Long, String> contactNames = records.contactNames(rows.stream().map(Deal::getContactId).toList());
        return d -> DealView.of(d, stages.get(d.getStageId()), accountNames.get(d.getAccountId()), contactNames.get(d.getContactId()));
    }
}
