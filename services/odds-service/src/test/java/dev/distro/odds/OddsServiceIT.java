package dev.distro.odds;

import com.fasterxml.jackson.databind.JsonNode;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.contracts.EventContracts;
import dev.distro.contracts.testing.TopicProbe;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OddsServiceIT extends AbstractIT {

    @Autowired
    TestRestTemplate http;

    TopicProbe probe;

    @BeforeEach
    void openProbe() {
        probe = new TopicProbe(KAFKA.getBootstrapServers(), Topics.ODDS_CHANGED, Topics.MARKET_SETTLED);
    }

    @AfterEach
    void closeProbe() {
        probe.close();
    }

    @Test
    void seedPricesAreRelayedFromTheOutboxAndHonourTheContract() {
        // The SQL migration builds these payloads by hand, so this is the test that catches a
        // seed row drifting from the schema.
        List<ConsumerRecord<String, String>> seeded = probe.await(
                r -> r.topic().equals(Topics.ODDS_CHANGED) && JsonCodec.decode(r.value(), JsonNode.class).path("version").asLong() == 1,
                14, Duration.ofSeconds(30));
        seeded.forEach(r -> EventContracts.assertHonours(Topics.ODDS_CHANGED, r.value()));
        assertThat(seeded).allSatisfy(r -> assertThat(r.key()).startsWith("m-"));
    }

    @Test
    void priceChangeIsPersistedAndPublishedWithNextVersion() {
        ResponseEntity<String> resp = http.exchange("/selections/s-2001-home/price", HttpMethod.PUT,
                new HttpEntity<>(Map.of("price", 1.72)), String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        long version = JsonCodec.decode(resp.getBody(), JsonNode.class).path("version").asLong();

        ConsumerRecord<String, String> published = probe.await(r -> r.value().contains("\"selectionId\":\"s-2001-home\"")
                && JsonCodec.decode(r.value(), JsonNode.class).path("version").asLong() == version, 1, Duration.ofSeconds(20)).get(0);
        JsonNode body = JsonCodec.decode(published.value(), JsonNode.class);
        assertThat(body.path("price").decimalValue()).isEqualByComparingTo("1.72");
        assertThat(body.path("previousPrice").isNumber()).isTrue();
        assertThat(published.key()).isEqualTo("m-2001");
    }

    @Test
    void quoteEndpointHonoursTheHttpContractBetServiceRelies() {
        ResponseEntity<String> resp = http.getForEntity("/selections/s-1001-draw", String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        EventContracts.assertHonours("odds-api.selection", resp.getBody());
        assertThat(http.getForEntity("/selections/nope", String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void settlementFreezesPricesAndPublishesResult() {
        ResponseEntity<String> settle = http.postForEntity("/markets/m-3002/settle",
                Map.of("winningSelectionId", "s-3002-p1"), String.class);
        assertThat(settle.getStatusCode()).isEqualTo(HttpStatus.OK);

        probe.await(r -> r.topic().equals(Topics.MARKET_SETTLED) && r.value().contains("m-3002"), 1, Duration.ofSeconds(20))
                .forEach(r -> EventContracts.assertHonours(Topics.MARKET_SETTLED, r.value()));

        ResponseEntity<String> lateChange = http.exchange("/selections/s-3002-p2/price", HttpMethod.PUT,
                new HttpEntity<>(Map.of("price", 3.00)), String.class);
        assertThat(lateChange.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<String> again = http.postForEntity("/markets/m-3002/settle",
                Map.of("winningSelectionId", "s-3002-p2"), String.class);
        assertThat(again.getStatusCode()).as("a market settles exactly once").isEqualTo(HttpStatus.CONFLICT);
    }
}
