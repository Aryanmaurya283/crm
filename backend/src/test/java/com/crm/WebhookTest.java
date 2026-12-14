package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.crm.integrations.webhook.UrlGuard;
import com.crm.integrations.webhook.WebhookSender;
import com.crm.live.email.EmailOutbox;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WebhookTest extends SalesTestBase {

    @Autowired WebhookSender sender;
    @Autowired EmailOutbox outbox;

    /** A stand-in for the revenue system: records what it receives and answers with {@link #answer}. */
    record Received(Map<String, List<String>> headers, String body) {
        String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().get(0)).findFirst().orElse(null);
        }
    }

    HttpServer receiver;
    final List<Received> received = new CopyOnWriteArrayList<>();
    final AtomicInteger answer = new AtomicInteger(200);
    String hookUrl;

    @BeforeEach
    void startReceiver() throws IOException {
        receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/hook", exchange -> {
            received.add(new Received(Map.copyOf(exchange.getRequestHeaders()),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            exchange.sendResponseHeaders(answer.get(), -1);
            exchange.close();
        });
        receiver.start();
        hookUrl = "http://127.0.0.1:" + receiver.getAddress().getPort() + "/hook";
    }

    @AfterEach
    void stopReceiver() {
        receiver.stop(0);
    }

    @Test
    void aStageMoveReachesTheRevenueSystemSignedAndComplete() throws Exception {
        var created = post(admin, "/api/v1/admin/webhooks", "{\"url\":\"%s\",\"description\":\"Revenue\",\"events\":[\"deal.stage_changed\",\"deal.won\"]}"
                .formatted(hookUrl)).andExpect(status().isCreated());
        String secret = read(created, "$.secret");
        assertThat(secret).startsWith("whsec_");
        get(admin, "/api/v1/admin/webhooks").andExpect(jsonPath("$[0].secretHint").value(org.hamcrest.Matchers.not(secret)));

        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        post(rep, "/api/v1/deals/" + deal + "/stage", "{\"version\":%d,\"stageId\":%d}".formatted(version("deals", deal), stage("Prospect")))
                .andExpect(status().isOk());

        assertThat(sender.deliver()).isEqualTo(1);
        assertThat(received).hasSize(1);
        Received hook = received.get(0);
        String body = hook.body();
        assertThat((String) JsonPath.read(body, "$.type")).isEqualTo("deal.stage_changed");
        assertThat((String) JsonPath.read(body, "$.workspace")).isEqualTo("demo");
        assertThat((String) JsonPath.read(body, "$.data.deal.stage.name")).isEqualTo("Prospect");
        assertThat((String) JsonPath.read(body, "$.data.previousStage.name")).isEqualTo("Lead");
        assertThat((String) JsonPath.read(body, "$.data.deal.amount")).isEqualTo("50000.00");
        assertThat((String) JsonPath.read(body, "$.data.deal.currency")).isEqualTo("INR");
        assertThat((String) JsonPath.read(body, "$.data.deal.account.name")).isEqualTo("Acme");
        assertThat((String) JsonPath.read(body, "$.data.deal.owner.email")).isEqualTo("priya@demo.test");
        assertThat((String) JsonPath.read(body, "$.actor.name")).isEqualTo("Priya Rep");

        // The receiver checks the signature with the shared secret
        assertThat(hook.header("Pipewise-Event")).isEqualTo("deal.stage_changed");
        assertThat(hook.header("Pipewise-Event-Id")).isEqualTo(JsonPath.read(body, "$.id"));
        String[] parts = hook.header("Pipewise-Signature").split(",");
        long t = Long.parseLong(parts[0].substring(2));
        assertThat(parts[1]).isEqualTo("v1=" + WebhookSender.sign(secret, t, body));
        assertThat(Math.abs(System.currentTimeMillis() / 1000 - t)).isLessThan(60);

        long endpoint = jdbc.queryForObject("SELECT id FROM webhook_endpoints", Long.class);
        get(admin, "/api/v1/admin/webhooks/" + endpoint + "/deliveries").andExpect(jsonPath("$[0].status").value("SENT"))
                .andExpect(jsonPath("$[0].responseCode").value(200));
        // deal.created was not subscribed to
        assertThat(sender.deliver()).isZero();
    }

    @Test
    void aFailingReceiverIsRetriedUntilItRecovers() throws Exception {
        webhook("deal.created");
        answer.set(503);
        deal(rep, "Order", account(rep, "Acme"));

        assertThat(sender.deliver()).isZero();
        assertThat(jdbc.queryForObject("SELECT status || ' ' || attempts || ' ' || response_code FROM webhook_deliveries", String.class))
                .isEqualTo("PENDING 1 503");
        assertThat(sender.deliver()).isZero(); // not due again for a minute

        answer.set(200);
        jdbc.update("UPDATE webhook_deliveries SET next_attempt_at = now()");
        assertThat(sender.deliver()).isEqualTo(1);
        assertThat(received).hasSize(2);
        // The same event id both times, so the receiver can ignore the repeat
        assertThat(received.get(0).header("Pipewise-Event-Id")).isEqualTo(received.get(1).header("Pipewise-Event-Id"));
    }

    @Test
    void aReceiverThatKeepsFailingIsSwitchedOffAndAdminsAreTold() throws Exception {
        long endpoint = webhook("deal.created");
        answer.set(500);
        deal(rep, "Order", account(rep, "Acme"));
        deal(rep, "Second", account(rep, "Beta"));
        jdbc.update("UPDATE webhook_endpoints SET consecutive_failures = 9");
        jdbc.update("UPDATE webhook_deliveries SET attempts = 7 WHERE id = (SELECT min(id) FROM webhook_deliveries)");
        jdbc.update("UPDATE webhook_deliveries SET next_attempt_at = now() + INTERVAL '1 hour' WHERE id = (SELECT max(id) FROM webhook_deliveries)");

        sender.deliver();

        get(admin, "/api/v1/admin/webhooks").andExpect(jsonPath("$[0].active").value(false))
                .andExpect(jsonPath("$[0].disabledReason").value(org.hamcrest.Matchers.startsWith("Switched off automatically")));
        assertThat(jdbc.queryForList("SELECT status::text FROM webhook_deliveries", String.class)).containsOnly("FAILED");
        outbox.deliver();
        assertThat(mailer.sent()).extracting(RecordingMailer.Sent::subject).containsExactly("Webhook switched off: " + hookUrl);

        // Fixed: switch it back on and resend what failed
        answer.set(200);
        put(admin, "/api/v1/admin/webhooks/" + endpoint, "{\"url\":\"%s\",\"events\":[\"deal.created\"],\"active\":true}".formatted(hookUrl))
                .andExpect(status().isOk()).andExpect(jsonPath("$.consecutiveFailures").value(0));
        post(admin, "/api/v1/admin/webhooks/" + endpoint + "/retry-failed", "").andExpect(jsonPath("$.queued").value(2));
        assertThat(sender.deliver()).isEqualTo(2);
    }

    @Test
    void sendTestPingsTheEndpoint() throws Exception {
        long endpoint = webhook("deal.won");
        post(admin, "/api/v1/admin/webhooks/" + endpoint + "/test", "").andExpect(status().isAccepted());
        assertThat(sender.deliver()).isEqualTo(1);
        assertThat((String) JsonPath.read(received.get(0).body(), "$.type")).isEqualTo("ping");
    }

    @Test
    void onlyAdminsManageWebhooksAndOnlyTheirOwnCompanys() throws Exception {
        long endpoint = webhook("deal.won");
        get(manager, "/api/v1/admin/webhooks").andExpect(status().isForbidden());
        Session otherAdmin = loginTo("other", "admin@other.test");
        get(otherAdmin, "/api/v1/admin/webhooks").andExpect(jsonPath("$").isEmpty());
        delete(otherAdmin, "/api/v1/admin/webhooks/" + endpoint).andExpect(status().isNotFound());
        post(admin, "/api/v1/admin/webhooks", "{\"url\":\"%s\",\"events\":[\"no.such\"]}".formatted(hookUrl))
                .andExpect(status().isBadRequest());
    }

    @Test
    void webhooksCannotBePointedAtInternalAddresses() {
        UrlGuard strict = new UrlGuard(false);
        assertThatThrownBy(() -> strict.check("http://example.com/hook")).hasMessageContaining("https://");
        for (String url : List.of("https://169.254.169.254/latest/meta-data/", "https://127.0.0.1/", "https://10.0.0.5/x",
                "https://192.168.1.10/", "https://172.16.0.1/", "https://[::1]/", "https://100.64.0.1/", "https://0.0.0.0/")) {
            assertThatThrownBy(() -> strict.check(url)).as(url).hasMessageContaining("private or internal");
        }
        assertThatThrownBy(() -> strict.check("https://user:pass@93.184.215.14/")).hasMessageContaining("user name");
        assertThat(strict.check("https://93.184.215.14/hook").getHost()).isEqualTo("93.184.215.14");
    }

    private long webhook(String event) throws Exception {
        return Long.parseLong(read(post(admin, "/api/v1/admin/webhooks", "{\"url\":\"%s\",\"events\":[\"%s\"]}"
                .formatted(hookUrl, event)).andExpect(status().isCreated()), "$.endpoint.id").toString());
    }
}
