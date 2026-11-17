package com.crm.live;

import com.crm.identity.AccessScope;
import com.crm.identity.AccessScopes;
import com.crm.identity.Permission;
import com.crm.identity.security.CurrentUser;
import com.crm.identity.security.UserStatusCache;
import com.crm.identity.security.UserStatusCache.UserStatus;
import com.crm.shared.events.EventLog.Recorded;
import com.crm.shared.tenancy.TenantContext;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Pushes each feed event to the connected users allowed to see it, after its transaction commits
 * (a rolled-back change never appears on anyone's screen).
 *
 * <p>Pushing happens on a small background pool, so a slow browser never slows down the request
 * that caused the event. The feed is best-effort: if the queue is full the item is dropped, and the
 * browser fills any gap from {@code GET /api/v1/feed} when it reconnects or refreshes.
 */
@Component
public class LivePush {

    static final String QUEUE = "/queue/feed";
    private static final Logger log = LoggerFactory.getLogger(LivePush.class);

    private final SimpUserRegistry connected;
    private final SimpMessagingTemplate messaging;
    private final FeedFormatter formatter;
    private final UserStatusCache statuses;
    private final AccessScopes scopes;
    private final Cache<Long, AccessScope> scopeCache;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(10_000), (task, executor) -> log.warn("Live feed queue full; an item was dropped"));

    public LivePush(SimpUserRegistry connected, SimpMessagingTemplate messaging, FeedFormatter formatter,
                    UserStatusCache statuses, AccessScopes scopes, @Value("${app.auth.status-cache-ttl:30s}") Duration ttl) {
        this.connected = connected;
        this.messaging = messaging;
        this.formatter = formatter;
        this.statuses = statuses;
        this.scopes = scopes;
        this.scopeCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(10_000).build();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(Recorded event) {
        if (FeedFormatter.FEED_TYPES.contains(event.type()) && !listeners(event.tenantId()).isEmpty()) {
            pool.execute(() -> push(event));
        }
    }

    private void push(Recorded event) {
        try {
            TenantContext.runAs(event.tenantId(), () -> {
                FeedItem item = formatter.format(List.of(event)).get(0);
                Long subject = FeedFormatter.subjectUser(event);
                for (LivePrincipal listener : listeners(event.tenantId())) {
                    if (canSee(listener, subject)) {
                        messaging.convertAndSendToUser(listener.getName(), QUEUE, item);
                    }
                }
            });
        } catch (RuntimeException e) {
            log.warn("Could not push feed event {}", event.id(), e);
        }
    }

    private List<LivePrincipal> listeners(int tenantId) {
        return connected.getUsers().stream()
                .map(u -> u.getPrincipal() instanceof LivePrincipal p ? p : null)
                .filter(p -> p != null && p.user().tenantId() == tenantId)
                .toList();
    }

    /** Re-checked on every push: a connection outlives its access token, so status changes must still apply. */
    private boolean canSee(LivePrincipal listener, Long subject) {
        UserStatus status = statuses.get(listener.user().id()).orElse(null);
        if (status == null || !status.active() || status.tokenVersion() != listener.tokenVersion()) {
            return false;
        }
        CurrentUser now = new CurrentUser(status.id(), status.tenantId(), status.name(), status.role(), status.teamId());
        if (now.can(Permission.VIEW_ALL_RECORDS)) {
            return true;
        }
        return subject != null && scopeCache.get(now.id(), id -> scopes.of(now)).includes(subject);
    }

    @PreDestroy
    void stop() {
        pool.shutdown();
    }
}
