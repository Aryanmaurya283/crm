package com.crm.service;

import static com.crm.service.UserService.blankToNull;

import com.crm.domain.Client;
import com.crm.domain.EventType;
import com.crm.domain.LeadSource;
import com.crm.domain.Notification;
import com.crm.domain.Role;
import com.crm.domain.Stage;
import com.crm.domain.User;
import com.crm.dto.ClientDto;
import com.crm.dto.EventDto;
import com.crm.dto.Requests;
import com.crm.live.EventService;
import com.crm.live.NotificationService;
import com.crm.repo.ClientRepository;
import com.crm.repo.EventRepository;
import com.crm.repo.UserRepository;
import com.crm.security.CurrentUser;
import com.crm.web.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClientService {

    private final ClientRepository clients;
    private final UserRepository users;
    private final EventRepository eventRepository;
    private final EventService events;
    private final NotificationService notifications;

    public ClientService(ClientRepository clients, UserRepository users, EventRepository eventRepository,
                         EventService events, NotificationService notifications) {
        this.clients = clients;
        this.users = users;
        this.eventRepository = eventRepository;
        this.events = events;
        this.notifications = notifications;
    }

    /** Marketing persons only ever see their own clients; admins may filter by owner. */
    @Transactional(readOnly = true)
    public List<ClientDto> search(CurrentUser me, Long ownerId, Stage stage, LeadSource source, String query) {
        Long owner = me.isAdmin() ? ownerId : me.id();
        return clients.search(owner, stage, source, likePattern(query)).stream().map(ClientDto::of).toList();
    }

    /**
     * Lower-cased LIKE pattern for the repository searches, or "" to match everything. LIKE wildcards in
     * the user's text are escaped with '!', so searching for "50%" means the literal text.
     */
    public static String likePattern(String query) {
        if (query == null || query.isBlank()) {
            return "";
        }
        String escaped = query.trim().toLowerCase().replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }

    @Transactional(readOnly = true)
    public ClientDto get(CurrentUser me, Long id) {
        return ClientDto.of(loadAccessible(me, id));
    }

    @Transactional(readOnly = true)
    public List<EventDto> timeline(CurrentUser me, Long id) {
        loadAccessible(me, id);
        return eventRepository.findByClient(id).stream().map(EventDto::of).toList();
    }

    @Transactional
    public ClientDto create(CurrentUser me, Requests.SaveClient req) {
        User actor = users.getReferenceById(me.id());
        Client client = new Client();
        if (me.isAdmin() && req.ownerId() == null) {
            throw ApiException.badRequest("Choose which marketing person this client belongs to");
        }
        // Clients always belong to a marketing person; for marketing persons that is themselves
        client.setOwner(me.isAdmin() ? findMarketingPerson(req.ownerId()) : actor);
        applyDetails(client, req);
        client.setSource(req.source() == null ? LeadSource.OTHER : req.source());
        client.setExpectedValue(orZero(req.expectedValue()));
        Stage stage = req.stage() == null ? Stage.LEAD : req.stage();
        client.setStage(stage);
        if (stage == Stage.CLIENT) {
            client.setClosedValue(req.closedValue() != null ? req.closedValue() : client.getExpectedValue());
            client.setConvertedAt(Instant.now());
        }
        clients.save(client);

        String value = stage == Stage.CLIENT ? Money.format(client.getClosedValue()) : Money.format(client.getExpectedValue());
        String assigned = client.getOwner().getId().equals(me.id()) ? "" : " for " + client.getOwner().getName();
        String via = client.getSource() == LeadSource.OTHER ? "" : " via " + client.getSource().label();
        events.record(actor, client, EventType.CLIENT_CREATED,
                "added " + stage.label().toLowerCase() + " " + client.getName() + " (" + value + ")" + via + assigned);
        if (!client.getOwner().getId().equals(me.id())) {
            notifications.notify(client.getOwner().getId(), Notification.Type.CLIENT_ASSIGNED,
                    "New " + stage.label().toLowerCase() + " assigned to you", client.getName() + " (" + value + ")",
                    link(client));
        }
        return ClientDto.of(client);
    }

    @Transactional
    public ClientDto update(CurrentUser me, Long id, Requests.SaveClient req) {
        Client client = loadAccessible(me, id);
        if (req.version() != null && req.version() != client.getVersion()) {
            throw ApiException.conflict("Someone else changed this client while you were editing. Reload to see their changes.");
        }
        User actor = users.getReferenceById(me.id());

        BigDecimal oldExpected = client.getExpectedValue();
        BigDecimal oldClosed = client.getClosedValue();
        List<String> oldDetails = details(client);
        applyDetails(client, req);
        if (req.source() != null) {
            client.setSource(req.source());
        }
        if (req.expectedValue() != null) {
            client.setExpectedValue(req.expectedValue());
        }
        if (client.getStage() == Stage.CLIENT && req.closedValue() != null) {
            client.setClosedValue(req.closedValue());
        }

        boolean expectedChanged = oldExpected.compareTo(client.getExpectedValue()) != 0;
        boolean closedChanged = !Objects.equals(normalize(oldClosed), normalize(client.getClosedValue()));
        if (closedChanged) {
            events.record(actor, client, EventType.DEAL_UPDATED, "updated closed value of " + client.getName()
                    + " from " + Money.format(oldClosed) + " to " + Money.format(client.getClosedValue()));
        } else if (expectedChanged) {
            events.record(actor, client, EventType.DEAL_UPDATED, "updated expected value of " + client.getName()
                    + " from " + Money.format(oldExpected) + " to " + Money.format(client.getExpectedValue()));
        }
        if (!oldDetails.equals(details(client))) {
            events.record(actor, client, EventType.CLIENT_UPDATED, "updated details of " + client.getName());
        }

        if (req.stage() != null && req.stage() != client.getStage()) {
            moveStage(actor, client, req.stage(), req.closedValue());
        }
        return flushed(client);
    }

    @Transactional
    public ClientDto changeStage(CurrentUser me, Long id, Requests.ChangeStage req) {
        Client client = loadAccessible(me, id);
        if (req.stage() != client.getStage()) {
            moveStage(users.getReferenceById(me.id()), client, req.stage(), req.closedValue());
        }
        return flushed(client);
    }

    @Transactional
    public ClientDto reassign(CurrentUser me, Long id, Long ownerId) {
        Client client = loadAccessible(me, id);
        User from = client.getOwner();
        User to = findMarketingPerson(ownerId);
        if (!from.getId().equals(to.getId())) {
            client.setOwner(to);
            User actor = users.getReferenceById(me.id());
            events.record(actor, client, EventType.CLIENT_REASSIGNED,
                    "reassigned " + client.getName() + " from " + from.getName() + " to " + to.getName());
            notifications.notify(to.getId(), Notification.Type.CLIENT_ASSIGNED,
                    client.getName() + " is now yours", actor.getName() + " reassigned this " + client.getStage().label().toLowerCase()
                            + " from " + from.getName(), link(client));
            notifications.notify(from.getId(), Notification.Type.CLIENT_REASSIGNED_AWAY,
                    client.getName() + " was moved to " + to.getName(), "Reassigned by " + actor.getName(), null);
        }
        return flushed(client);
    }

    @Transactional
    public void delete(CurrentUser me, Long id) {
        Client client = loadAccessible(me, id);
        events.record(users.getReferenceById(me.id()), null, EventType.CLIENT_DELETED,
                "deleted " + client.getStage().label().toLowerCase() + " " + client.getName()
                        + " (owned by " + client.getOwner().getName() + ")");
        clients.delete(client);
    }

    /**
     * Writes pending changes before building the response. The @Version bump and @PreUpdate timestamp
     * only happen at flush; without this the caller would get the old version back and its next save
     * would be wrongly rejected as a conflict.
     */
    private ClientDto flushed(Client client) {
        clients.flush();
        return ClientDto.of(client);
    }

    /** Loads a client the current user may see, or fails with 404 so ids of others' clients are not revealed. */
    Client loadAccessible(CurrentUser me, Long id) {
        Client client = clients.findWithOwner(id).orElseThrow(() -> ApiException.notFound("Client"));
        if (!me.isAdmin() && !client.getOwner().getId().equals(me.id())) {
            throw ApiException.notFound("Client");
        }
        return client;
    }

    private void moveStage(User actor, Client client, Stage to, BigDecimal closedValue) {
        Stage from = client.getStage();
        client.setStage(to);
        String message = "moved " + client.getName() + " from " + from.label() + " to " + to.label();
        if (to == Stage.CLIENT) {
            client.setClosedValue(closedValue != null ? closedValue : client.getExpectedValue());
            client.setConvertedAt(Instant.now());
            message += " — won " + Money.format(client.getClosedValue());
        } else if (from == Stage.CLIENT) {
            client.setClosedValue(null);
            client.setConvertedAt(null);
        }
        events.record(actor, client, EventType.STAGE_CHANGED, message);

        if (to == Stage.CLIENT) {
            notifications.notifyAdmins(actor.getId(), Notification.Type.DEAL_WON,
                    client.getOwner().getName() + " won " + client.getName(),
                    Money.format(client.getClosedValue()), link(client));
        }
        if (!client.getOwner().getId().equals(actor.getId())) {
            notifications.notify(client.getOwner().getId(), Notification.Type.CLIENT_CHANGED,
                    actor.getName() + " moved " + client.getName() + " to " + to.label(), null, link(client));
        }
    }

    private static String link(Client client) {
        return "/clients/" + client.getId();
    }

    private User findMarketingPerson(Long id) {
        User user = users.findById(id).orElseThrow(() -> ApiException.notFound("Marketing person"));
        if (user.getRole() != Role.MARKETING || !user.isActive()) {
            throw ApiException.badRequest("Clients can only be assigned to an active marketing person");
        }
        return user;
    }

    private static void applyDetails(Client client, Requests.SaveClient req) {
        client.setName(req.name().trim());
        client.setCompany(blankToNull(req.company()));
        client.setEmail(blankToNull(req.email()));
        client.setPhone(blankToNull(req.phone()));
        client.setNotes(blankToNull(req.notes()));
    }

    private static List<String> details(Client c) {
        return java.util.Arrays.asList(c.getName(), c.getCompany(), c.getEmail(), c.getPhone(), c.getNotes(), c.getSource().name());
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal normalize(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros();
    }
}
