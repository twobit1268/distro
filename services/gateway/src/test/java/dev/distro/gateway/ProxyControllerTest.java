package dev.distro.gateway;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The gateway is a pass-through; these tests pin down exactly what passes through. */
class ProxyControllerTest {

    MockWebServer upstream;
    WebTestClient client;

    @BeforeEach
    void setUp() throws IOException {
        upstream = new MockWebServer();
        upstream.start();
        String url = upstream.url("/").toString().replaceAll("/$", "");
        client = WebTestClient.bindToController(new ProxyController(WebClient.builder(), url, url, url)).build();
    }

    @AfterEach
    void tearDown() throws IOException {
        upstream.shutdown();
    }

    @Test
    void forwardsHistoryLimit_regressionForTruncatedReconciliation() throws InterruptedException {
        upstream.enqueue(new MockResponse().setBody("[]").addHeader("Content-Type", "application/json"));
        client.get().uri("/api/bets?userId=alice&limit=200").exchange().expectStatus().isOk();
        RecordedRequest req = upstream.takeRequest(1, TimeUnit.SECONDS);
        assertThat(req.getPath()).isEqualTo("/bets?userId=alice&limit=200");
    }

    @Test
    void turnsUserIdIntoTrustedHeaderAndKeepsIdempotencyKey() throws InterruptedException {
        upstream.enqueue(new MockResponse().setResponseCode(202).setBody("{}").addHeader("Content-Type", "application/json"));
        client.post().uri("/api/bets?userId=bob").header("Idempotency-Key", "k-1")
                .bodyValue("{\"selectionId\":\"s\"}").exchange().expectStatus().isEqualTo(HttpStatus.ACCEPTED);
        RecordedRequest req = upstream.takeRequest(1, TimeUnit.SECONDS);
        assertThat(req.getHeader("X-User-Id")).isEqualTo("bob");
        assertThat(req.getHeader("Idempotency-Key")).isEqualTo("k-1");
    }

    @Test
    void relaysProblemDetailsUnchanged() {
        upstream.enqueue(new MockResponse().setResponseCode(409)
                .setBody("{\"code\":\"PRICE_CHANGED\",\"currentPrice\":1.9}").addHeader("Content-Type", "application/problem+json"));
        client.post().uri("/api/bets?userId=bob").header("Idempotency-Key", "k-2").bodyValue("{}")
                .exchange().expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("PRICE_CHANGED");
    }

    @Test
    void upstreamDownIs502() throws IOException {
        upstream.shutdown();
        client.get().uri("/api/markets").exchange().expectStatus().isEqualTo(HttpStatus.BAD_GATEWAY);
    }
}
