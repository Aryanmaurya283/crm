package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.live.email.OverdueFollowUps;
import com.crm.shared.events.EntityType;
import com.crm.shared.events.EventLog;
import com.crm.shared.events.EventType;
import com.crm.shared.tenancy.TenantContext;
import java.lang.reflect.Type;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/** The admin's live view: what reps do appears on the right screens within moments, and nowhere else. */
class LiveFeedTest extends SalesTestBase {

    @LocalServerPort int port;
    @Autowired OverdueFollowUps overdue;
    @Autowired EventLog events;
    @Autowired TransactionTemplate tx;

    private final List<StompSession> sessions = new ArrayList<>();

    @AfterEach
    void disconnect() {
        sessions.forEach(s -> {
            if (s.isConnected()) {
                s.disconnect();
            }
        });
    }

    @Test
    void managersAndAdminsSeeTheirRepsWorkLiveOthersDoNot() throws Exception {
        BlockingQueue<Map<String, Object>> managerFeed = listen(manager);
        BlockingQueue<Map<String, Object>> adminFeed = listen(admin);
        BlockingQueue<Map<String, Object>> outsiderFeed = listen(outsider);

        account(rep, "Acme");

        Map<String, Object> item = managerFeed.poll(5, TimeUnit.SECONDS);
        assertThat(item).isNotNull();
        assertThat(item.get("summary")).isEqualTo("Priya Rep added the account Acme");
        assertThat(item.get("actorName")).isEqualTo("Priya Rep");
        assertThat(adminFeed.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(outsiderFeed.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void wonDealsShowTheAmountInTheCompanysCurrency() throws Exception {
        BlockingQueue<Map<String, Object>> feed = listen(manager);
        long deal = deal(rep, "ERP rollout", account(rep, "Acme"));
        post(rep, "/api/v1/deals/" + deal + "/stage", "{\"version\":0,\"stageId\":%d}".formatted(stage("Client")))
                .andExpect(status().isOk());

        List<String> summaries = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Map<String, Object> item = feed.poll(5, TimeUnit.SECONDS);
            if (item != null) {
                summaries.add((String) item.get("summary"));
            }
        }
        assertThat(summaries).contains("Priya Rep won ERP rollout (₹50,000.00)", "Priya Rep moved ERP rollout to Client");
    }

    @Test
    void aRolledBackChangeNeverAppears() throws Exception {
        BlockingQueue<Map<String, Object>> feed = listen(admin);
        TenantContext.runAs(demo, () -> tx.executeWithoutResult(status -> {
            events.record(EventType.ACCOUNT_CREATED, EntityType.ACCOUNT, 1L, priya.getId(), Map.of("name", "Ghost"));
            status.setRollbackOnly();
        }));
        assertThat(feed.poll(1, TimeUnit.SECONDS)).isNull();
        assertThat(countEvents("ACCOUNT_CREATED")).isZero();
    }

    @Test
    void connectingNeedsAValidAccessToken() {
        assertThatThrownBy(() -> connect("not-a-token")).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> connect(null)).isInstanceOf(Exception.class);
    }

    @Test
    void nobodyCanSubscribeToAnotherUsersQueue() throws Exception {
        StompSession session = connect(manager.accessToken());
        session.subscribe("/queue/feed-user" + priya.getId(), handler(new LinkedBlockingQueue<>()));
        long deadline = System.currentTimeMillis() + 5000;
        while (session.isConnected() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertThat(session.isConnected()).isFalse();
    }

    @Test
    void theFeedHistoryFollowsTheSameScopeAndIncludesOverdueFollowUps() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        account(outsider, "Olu Co");
        post(rep, "/api/v1/tasks", "{\"title\":\"Call back\",\"dueAt\":\"%s\",\"dealId\":%d}"
                .formatted(Instant.now().minus(1, ChronoUnit.HOURS), deal)).andExpect(status().isCreated());
        overdue.run();

        List<String> managerSees = read(get(manager, "/api/v1/feed"), "$.items[*].summary");
        assertThat(managerSees).contains("Priya Rep's follow-up \"Call back\" is overdue", "Priya Rep added the account Acme")
                .noneMatch(s -> s.contains("Olu Co"));
        List<String> outsiderSees = read(get(outsider, "/api/v1/feed"), "$.items[*].summary");
        assertThat(outsiderSees).containsExactly("Olu Rep added the account Olu Co");
        // Logins are audited but are not feed items
        assertThat(IntegrationTest.<List<String>>read(get(admin, "/api/v1/feed?limit=100"), "$.items[*].type"))
                .doesNotContain("LOGIN_SUCCEEDED");
    }

    private BlockingQueue<Map<String, Object>> listen(Session s) throws Exception {
        BlockingQueue<Map<String, Object>> queue = new LinkedBlockingQueue<>();
        StompSession session = connect(s.accessToken());
        session.subscribe("/user/queue/feed", handler(queue));
        // Let the subscription reach the broker before anything is published
        Thread.sleep(300);
        return queue;
    }

    private StompSession connect(String token) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new JacksonJsonMessageConverter());
        StompHeaders headers = new StompHeaders();
        if (token != null) {
            headers.add("Authorization", "Bearer " + token);
        }
        StompSession session = client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    private static StompFrameHandler handler(BlockingQueue<Map<String, Object>> queue) {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                queue.add((Map<String, Object>) payload);
            }
        };
    }
}
