package dev.distro.bet;

import com.fasterxml.jackson.databind.JsonNode;
import dev.distro.common.events.FundsReservation;
import dev.distro.common.events.MarketSettled;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Drives bet-service through its real boundaries: HTTP in, Kafka in, Kafka out, real Postgres.
 * Other services are simulated by publishing their events; odds-service's price API is faked
 * with {@link FakePriceSource}.
 */
class BetLifecycleIT extends AbstractIT {

    @Autowired
    TestRestTemplate http;
    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    BetRepository bets;

    TopicProbe probe;
    String market;
    String home;
    String away;

    @BeforeEach
    void setUp() {
        probe = new TopicProbe(KAFKA.getBootstrapServers(), Topics.BET_PLACED, Topics.BET_SETTLED, Topics.BET_STATUS);
        // Fresh market per test so tests do not see each other's bets.
        market = "m-" + UUID.randomUUID().toString().substring(0, 8);
        home = market + "-home";
        away = market + "-away";
        prices.set(market, home, "2.00");
        prices.set(market, away, "3.00");
    }

    @AfterEach
    void tearDown() {
        probe.close();
    }

    @Test
    void fullLifecycle_placeReserveSettleWin() {
        UUID betId = UUID.randomUUID();
        ResponseEntity<String> resp = place(betId, "alice", home, "10.00", "2.00", "NONE");
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ConsumerRecord<String, String> placed = probe.await(isFor(Topics.BET_PLACED, betId), 1, Duration.ofSeconds(20)).get(0);
        EventContracts.assertHonours(Topics.BET_PLACED, placed.value());
        assertThat(placed.key()).isEqualTo(betId.toString());

        reservation(betId, FundsReservation.Outcome.RESERVED, null);
        await().atMost(Duration.ofSeconds(20)).until(() -> status(betId) == BetStatus.ACCEPTED);

        settle(market, home);
        await().atMost(Duration.ofSeconds(20)).until(() -> status(betId) == BetStatus.WON);

        ConsumerRecord<String, String> settled = probe.await(isFor(Topics.BET_SETTLED, betId), 1, Duration.ofSeconds(20)).get(0);
        EventContracts.assertHonours(Topics.BET_SETTLED, settled.value());
        assertThat(JsonCodec.decode(settled.value(), JsonNode.class).path("payout").decimalValue()).isEqualByComparingTo("20.00");

        List<String> statuses = probe.await(isFor(Topics.BET_STATUS, betId), 3, Duration.ofSeconds(20)).stream()
                .map(r -> JsonCodec.decode(r.value(), JsonNode.class).path("status").asText()).toList();
        assertThat(statuses).containsExactly("PENDING", "ACCEPTED", "WON");
    }

    @Test
    void oddsMovedAgainstBettor_isRejectedWith409AndNothingStored() {
        prices.set(market, home, "1.80");

        UUID betId = UUID.randomUUID();
        ResponseEntity<String> resp = place(betId, "alice", home, "10.00", "2.00", "HIGHER");

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode body = JsonCodec.decode(resp.getBody(), JsonNode.class);
        assertThat(body.path("code").asText()).isEqualTo("PRICE_CHANGED");
        assertThat(body.path("currentPrice").decimalValue()).isEqualByComparingTo("1.80");
        assertThat(bets.findById(betId)).isEmpty();
    }

    @Test
    void oddsDriftedInBettorsFavour_isAcceptedAtTheNewPrice() {
        prices.set(market, home, "2.20");

        UUID betId = UUID.randomUUID();
        ResponseEntity<String> resp = place(betId, "alice", home, "10.00", "2.00", "HIGHER");

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode body = JsonCodec.decode(resp.getBody(), JsonNode.class);
        assertThat(body.path("price").decimalValue()).isEqualByComparingTo("2.20");
        assertThat(body.path("requestedPrice").decimalValue()).isEqualByComparingTo("2.00");
        assertThat(body.path("priceMoved").asBoolean()).isTrue();
    }

    @Test
    void priceSourceDown_failsClosedWith503AndNothingStored() {
        prices.down(true);
        try {
            UUID betId = UUID.randomUUID();
            ResponseEntity<String> resp = place(betId, "alice", home, "10.00", "2.00", "ANY");
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(resp.getBody()).contains("PRICE_UNAVAILABLE");
            assertThat(bets.findById(betId)).isEmpty();
        } finally {
            prices.down(false);
        }
    }

    @Test
    void retryOfAnExistingBetIsAnsweredEvenWhileThePriceSourceIsDown() {
        UUID betId = UUID.randomUUID();
        assertThat(place(betId, "alice", home, "5.00", "2.00", "NONE").getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        prices.down(true);
        try {
            assertThat(place(betId, "alice", home, "5.00", "2.00", "NONE").getStatusCode()).isEqualTo(HttpStatus.OK);
        } finally {
            prices.down(false);
        }
    }

    @Test
    void retriedRequestWithSameKey_returnsTheOriginalBet() {
        UUID betId = UUID.randomUUID();
        assertThat(place(betId, "alice", home, "5.00", "2.00", "NONE").getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        ResponseEntity<String> retry = place(betId, "alice", home, "5.00", "2.00", "NONE");
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(JsonCodec.decode(retry.getBody(), JsonNode.class).path("id").asText()).isEqualTo(betId.toString());

        ResponseEntity<String> differentBetSameKey = place(betId, "alice", home, "50.00", "2.00", "NONE");
        assertThat(differentBetSameKey.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(probe.drain(isFor(Topics.BET_PLACED, betId), Duration.ofSeconds(3))).hasSize(1);
    }

    @Test
    void concurrentDoubleSubmit_createsExactlyOneBet() throws Exception {
        UUID betId = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<ResponseEntity<String>>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(() -> place(betId, "alice", home, "5.00", "2.00", "NONE"));
            }
            List<HttpStatus> codes = new ArrayList<>();
            for (Future<ResponseEntity<String>> f : pool.invokeAll(calls)) {
                codes.add(HttpStatus.valueOf(f.get().getStatusCode().value()));
            }
            assertThat(codes).containsOnly(HttpStatus.ACCEPTED, HttpStatus.OK);
            assertThat(codes).filteredOn(c -> c == HttpStatus.ACCEPTED).hasSize(1);
        } finally {
            pool.shutdown();
        }
        assertThat(probe.drain(isFor(Topics.BET_PLACED, betId), Duration.ofSeconds(3))).hasSize(1);
    }

    /**
     * The deterministic half of the race above (Bug 10): a request that lost the existence check
     * must hit the primary key, not quietly UPDATE the winner's row and emit a second bet.placed.
     */
    @Test
    void savingANewBetWithAnExistingKey_failsInsteadOfOverwriting() {
        UUID betId = UUID.randomUUID();
        assertThat(place(betId, "alice", home, "5.00", "2.00", "NONE").getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        Bet stored = bets.findById(betId).orElseThrow();

        Bet loser = new Bet(betId, "alice", stored.getMarketId(), home, new BigDecimal("5.00"),
                new BigDecimal("2.00"), new BigDecimal("2.00"), Instant.now());
        assertThatThrownBy(() -> bets.saveAndFlush(loser)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateReservationEvent_isProcessedOnce() {
        UUID betId = UUID.randomUUID();
        place(betId, "alice", home, "5.00", "2.00", "NONE");
        UUID eventId = UUID.randomUUID();
        String json = JsonCodec.encode(new FundsReservation(eventId, Instant.now(), betId, "alice",
                FundsReservation.Outcome.RESERVED, null, new BigDecimal("95.00")));
        kafka.send(Topics.WALLET_RESERVATION, betId.toString(), json);
        kafka.send(Topics.WALLET_RESERVATION, betId.toString(), json);

        await().atMost(Duration.ofSeconds(20)).until(() -> status(betId) == BetStatus.ACCEPTED);
        List<ConsumerRecord<String, String>> statuses = probe.drain(isFor(Topics.BET_STATUS, betId), Duration.ofSeconds(3));
        assertThat(statuses).hasSize(2); // PENDING + ACCEPTED, not a second ACCEPTED
    }

    @Test
    void insufficientFunds_rejectsTheBet() {
        UUID betId = UUID.randomUUID();
        place(betId, "alice", home, "5.00", "2.00", "NONE");
        reservation(betId, FundsReservation.Outcome.REJECTED, "INSUFFICIENT_FUNDS");
        await().atMost(Duration.ofSeconds(20)).until(() -> status(betId) == BetStatus.REJECTED);
        assertThat(bets.findById(betId).orElseThrow().getRejectReason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void marketSettlesWhileStakeReservationIsInFlight_betIsGradedWhenItIsAccepted() {
        UUID betId = UUID.randomUUID();
        place(betId, "alice", away, "10.00", "3.00", "NONE");
        settle(market, away);
        await().atMost(Duration.ofSeconds(20)).until(() -> marketSettled(market));
        assertThat(status(betId)).as("not graded while still PENDING").isEqualTo(BetStatus.PENDING);

        reservation(betId, FundsReservation.Outcome.RESERVED, null);

        await().atMost(Duration.ofSeconds(20)).until(() -> status(betId) == BetStatus.WON);
        probe.await(isFor(Topics.BET_SETTLED, betId), 1, Duration.ofSeconds(20));
    }

    @Test
    void betsOnASettledMarketAreRefused() {
        settle(market, home);
        await().atMost(Duration.ofSeconds(20)).until(() -> marketSettled(market));
        ResponseEntity<String> resp = place(UUID.randomUUID(), "alice", home, "5.00", "2.00", "ANY");
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(resp.getBody()).contains("MARKET_CLOSED");
    }

    // ---- helpers ----

    @Autowired
    MarketStateProjection marketState;
    @Autowired
    FakePriceSource prices;

    private boolean marketSettled(String marketId) {
        return marketState.winnerOf(marketId).isPresent();
    }

    private BetStatus status(UUID betId) {
        return bets.findById(betId).map(Bet::getStatus).orElse(null);
    }

    private void settle(String marketId, String winner) {
        kafka.send(Topics.MARKET_SETTLED, marketId,
                JsonCodec.encode(new MarketSettled(UUID.randomUUID(), Instant.now(), marketId, winner)));
    }

    private void reservation(UUID betId, FundsReservation.Outcome outcome, String reason) {
        kafka.send(Topics.WALLET_RESERVATION, betId.toString(), JsonCodec.encode(new FundsReservation(
                UUID.randomUUID(), Instant.now(), betId, "alice", outcome, reason, new BigDecimal("100.00"))));
    }

    private ResponseEntity<String> place(UUID key, String user, String selection, String stake, String quoted, String policy) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", key.toString());
        headers.set("X-User-Id", user);
        Map<String, Object> body = Map.of("selectionId", selection, "stake", new BigDecimal(stake),
                "quotedPrice", new BigDecimal(quoted), "acceptPriceChange", policy);
        return http.postForEntity("/bets", new HttpEntity<>(body, headers), String.class);
    }

    private static java.util.function.Predicate<ConsumerRecord<String, String>> isFor(String topic, UUID betId) {
        return r -> r.topic().equals(topic) && betId.toString().equals(r.key());
    }
}
