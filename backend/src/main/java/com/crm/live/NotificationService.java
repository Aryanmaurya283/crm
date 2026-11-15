package com.crm.live;

import com.crm.domain.Notification;
import com.crm.domain.Role;
import com.crm.domain.User;
import com.crm.repo.NotificationRepository;
import com.crm.repo.UserRepository;
import com.crm.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Personal notifications (the bell). Each one is stored, so nothing is lost while a user is offline,
 * and pushed to {@code /topic/users/{id}/notifications} after the transaction commits.
 */
@Service
public class NotificationService {

    public record NotificationDto(Long id, Notification.Type type, String title, String body, String link,
                                 boolean read, Instant createdAt) {
        static NotificationDto of(Notification n) {
            return new NotificationDto(n.getId(), n.getType(), n.getTitle(), n.getBody(), n.getLink(),
                    n.getReadAt() != null, n.getCreatedAt());
        }
    }

    public record Inbox(long unread, List<NotificationDto> items) {}

    record Push(Long userId, NotificationDto notification) {}

    private final NotificationRepository notifications;
    private final UserRepository users;
    private final ApplicationEventPublisher publisher;
    private final SimpMessagingTemplate messaging;

    public NotificationService(NotificationRepository notifications, UserRepository users,
                               ApplicationEventPublisher publisher, SimpMessagingTemplate messaging) {
        this.notifications = notifications;
        this.users = users;
        this.publisher = publisher;
        this.messaging = messaging;
    }

    /** Joins the caller's transaction, so a rolled-back action produces no notification. */
    @Transactional
    public void notify(Long userId, Notification.Type type, String title, String body, String link) {
        Notification saved = notifications.save(new Notification(userId, type, title, body, link));
        publisher.publishEvent(new Push(userId, NotificationDto.of(saved)));
    }

    /** Notifies every active admin except the one who caused it. */
    @Transactional
    public void notifyAdmins(Long exceptUserId, Notification.Type type, String title, String body, String link) {
        for (User admin : users.findByRoleOrderByName(Role.ADMIN)) {
            if (admin.isActive() && !Objects.equals(admin.getId(), exceptUserId)) {
                notify(admin.getId(), type, title, body, link);
            }
        }
    }

    @Transactional(readOnly = true)
    public Inbox inbox(Long userId, int limit) {
        List<NotificationDto> items = notifications
                .findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, Math.min(Math.max(limit, 1), 100)))
                .stream().map(NotificationDto::of).toList();
        return new Inbox(notifications.countByUserIdAndReadAtIsNull(userId), items);
    }

    @Transactional
    public void markRead(Long userId, Long id) {
        Notification n = notifications.findById(id)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Notification"));
        n.markRead();
    }

    @Transactional
    public void markAllRead(Long userId) {
        notifications.markAllRead(userId, Instant.now());
    }

    @TransactionalEventListener(fallbackExecution = true)
    void push(Push push) {
        messaging.convertAndSend("/topic/users/" + push.userId() + "/notifications", push.notification());
    }
}
