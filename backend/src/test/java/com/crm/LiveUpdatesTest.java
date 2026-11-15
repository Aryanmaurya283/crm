package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.crm.domain.Role;
import com.crm.domain.User;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/** End-to-end over a real WebSocket: actions reach the admin feed instantly, and topics are access-controlled. */
class LiveUpdatesTest extends IntegrationTest {

    @LocalServerPort int port;

    private final WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
    private StompSession session;

    LiveUpdatesTest() {
        stomp.setMessageConverter(new JacksonJsonMessageConverter());
    }

    @AfterEach
    void disconnect() {
        if (session != null && session.isConnected()) {
            session.disconnect();
        }
        stomp.stop();
    }

    @Test
    void adminSeesMarketingActivityAsItHappens() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        createUser("Priya", "priya@test.local", Role.MARKETING);
        String priya = login("priya@test.local");
        long client = createClient(priya, "Acme", "LEAD", 10_000);

        BlockingQueue<Map<String, Object>> received = subscribe(login("admin@test.local"), "/topic/admin/events");
        post(priya, "/api/clients/" + client + "/activities", "{\"type\":\"CALL\",\"description\":\"Discussed pricing\"}");

        Map<String, Object> event = received.poll(5, TimeUnit.SECONDS);
        assertThat(event).isNotNull();
        assertThat(event).containsEntry("type", "ACTIVITY_LOGGED").containsEntry("actorName", "Priya")
                .containsEntry("message", "logged a call with Acme: Discussed pricing");
    }

    @Test
    void ownerIsNotifiedWhenAnAdminChangesTheirClient() throws Exception {
        createUser("Admin", "admin@test.local", Role.ADMIN);
        User priya = createUser("Priya", "priya@test.local", Role.MARKETING);
        String admin = login("admin@test.local");
        long client = idOf(body(post(admin, "/api/clients", "{\"name\":\"Acme\",\"ownerId\":" + priya.getId() + "}")));

        BlockingQueue<Map<String, Object>> received =
                subscribe(login("priya@test.local"), "/topic/users/" + priya.getId() + "/events");
        patch(admin, "/api/clients/" + client + "/stage", "{\"stage\":\"PROSPECT\"}");

        Map<String, Object> event = received.poll(5, TimeUnit.SECONDS);
        assertThat(event).isNotNull().containsEntry("type", "STAGE_CHANGED");
    }

    @Test
    void marketingCannotListenToTheAdminFeed() throws Exception {
        createUser("Priya", "priya@test.local", Role.MARKETING);

        subscribe(login("priya@test.local"), "/topic/admin/events");

        // The server answers the forbidden SUBSCRIBE with an ERROR frame and closes the connection
        await().atMost(Duration.ofSeconds(5)).until(() -> !session.isConnected());
    }

    @Test
    void connectingWithoutAValidTokenFails() {
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        StompHeaders connect = new StompHeaders();
        connect.add("Authorization", "Bearer forged");

        assertThat(stomp.connectAsync("ws://localhost:" + port + "/ws", handshake, connect, new StompSessionHandlerAdapter() {})
                .handle((s, error) -> s != null && s.isConnected())
                .orTimeout(5, TimeUnit.SECONDS)
                .exceptionally(e -> false)
                .join()).isFalse();
    }

    private static long idOf(String json) {
        return ((Number) com.jayway.jsonpath.JsonPath.read(json, "$.id")).longValue();
    }

    private BlockingQueue<Map<String, Object>> subscribe(String token, String topic) throws Exception {
        StompHeaders connect = new StompHeaders();
        connect.add("Authorization", "Bearer " + token);
        session = stomp.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), connect,
                new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);

        BlockingQueue<Map<String, Object>> received = new LinkedBlockingQueue<>();
        session.subscribe(topic, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<String, Object>) payload);
            }
        });
        // SUBSCRIBE is fire-and-forget; give the broker a moment to register it before acting
        Thread.sleep(300);
        return received;
    }
}
