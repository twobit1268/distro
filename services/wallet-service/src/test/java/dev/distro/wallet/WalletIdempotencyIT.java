package dev.distro.wallet;

import com.fasterxml.jackson.databind.JsonNode;
import dev.distro.common.events.BetPlaced;
import dev.distro.common.events.BetSettled;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.contracts.testing.TopicProbe;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The wallet is where "exactly once" matters most, so these tests replay, duplicate and race
 * events on purpose and check the money afterwards.
 */
class WalletIdempotencyIT extends AbstractIT {

    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    TestRestTemplate http;
    @Autowired
    JdbcTemplate jdbc;

    TopicProbe probe;
    String user;

    @BeforeEach
    void setUp() {
        probe = new TopicProbe(KAFKA.getBootstrapServers(), Topics.WALLET_RESERVATION, Topics.BALANCE_CHANGED);
        user = "it-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @AfterEach
    void tearDown() {
        probe.close();
    }

    @Test
    void firstLookOpensAccountWithGrant() {
        JsonNode account = JsonCodec.decode(http.getForObject("/accounts/" + user, String.class), JsonNode.class);
        assertThat(account.path("balance").decimalValue()).isEqualByComparingTo("1000.00");
        // A second look must not grant again.
        http.getForObject("/accounts/" + user, String.class);
        assertThat(balance()).isEqualByComparingTo("1000.00");
        assertThat(ledgerRows("INITIAL_GRANT")).isEqualTo(1);
    }

    @Test
    void stakeIsReservedOnce_evenWhenTheSameEventIsDeliveredTwice() {
        BetPlaced placed = betPlaced(UUID.randomUUID(), "25.00");
        String json = JsonCodec.encode(placed);
        kafka.send(Topics.BET_PLACED, placed.betId().toString(), json);
        kafka.send(Topics.BET_PLACED, placed.betId().toString(), json);

        probe.await(r -> isReservationFor(r, placed.betId()), 1, Duration.ofSeconds(20));
        assertThat(probe.drain(r -> isReservationFor(r, placed.betId()), Duration.ofSeconds(3))).hasSize(1);
        assertThat(balance()).isEqualByComparingTo("975.00");
    }

    @Test
    void stakeIsReservedOnce_evenWhenTheRelayResendsUnderANewEventId() {
        // The inbox de-dups on eventId. This simulates a producer bug that re-emits the same bet
        // with a fresh eventId: the ledger's unique (reference, type) constraint still holds.
        UUID betId = UUID.randomUUID();
        kafka.send(Topics.BET_PLACED, betId.toString(), JsonCodec.encode(betPlaced(betId, "25.00")));
        kafka.send(Topics.BET_PLACED, betId.toString(), JsonCodec.encode(betPlaced(betId, "25.00")));

        probe.await(r -> isReservationFor(r, betId), 2, Duration.ofSeconds(20));
        assertThat(balance()).isEqualByComparingTo("975.00");
        assertThat(ledgerRows("STAKE")).isEqualTo(1);
    }

    @Test
    void payoutIsCreditedOnce_whenSettlementIsRedelivered() {
        UUID betId = UUID.randomUUID();
        kafka.send(Topics.BET_PLACED, betId.toString(), JsonCodec.encode(betPlaced(betId, "10.00")));
        probe.await(r -> isReservationFor(r, betId), 1, Duration.ofSeconds(20));

        String settled = JsonCodec.encode(new BetSettled(UUID.randomUUID(), Instant.now(), betId, user, "m-1",
                BetSettled.Result.WON, new BigDecimal("10.00"), new BigDecimal("35.00")));
        for (int i = 0; i < 3; i++) {
            kafka.send(Topics.BET_SETTLED, betId.toString(), settled);
        }

        await().atMost(Duration.ofSeconds(20)).until(() -> balance().compareTo(new BigDecimal("1025.00")) == 0);
        probe.drain(r -> false, Duration.ofSeconds(3));
        assertThat(balance()).isEqualByComparingTo("1025.00");
        assertThat(ledgerRows("PAYOUT")).isEqualTo(1);
    }

    @Test
    void insufficientFundsIsRejectedWithoutTouchingTheBalance() {
        UUID betId = UUID.randomUUID();
        kafka.send(Topics.BET_PLACED, betId.toString(), JsonCodec.encode(betPlaced(betId, "1000.01")));

        ConsumerRecord<String, String> r = probe.await(rec -> isReservationFor(rec, betId), 1, Duration.ofSeconds(20)).get(0);
        assertThat(r.value()).contains("REJECTED").contains("INSUFFICIENT_FUNDS");
        assertThat(balance()).isEqualByComparingTo("1000.00");
    }

    @Test
    void concurrentBetsCannotOverdrawTheAccount() throws Exception {
        // 20 bets of 100 against a 1000 balance, spread across partitions (keyed by betId) and
        // three listener threads. Exactly 10 may succeed. Without the row lock in
        // Ledger.lockBalance two threads could both read 100 and both debit.
        http.getForObject("/accounts/" + user, String.class);
        List<UUID> ids = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<?>> sends = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                UUID id = UUID.randomUUID();
                ids.add(id);
                sends.add(pool.submit(() -> kafka.send(Topics.BET_PLACED, id.toString(), JsonCodec.encode(betPlaced(id, "100.00")))));
            }
            for (Future<?> f : sends) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }

        List<ConsumerRecord<String, String>> results = probe.await(
                r -> r.topic().equals(Topics.WALLET_RESERVATION) && ids.stream().anyMatch(id -> id.toString().equals(r.key())),
                20, Duration.ofSeconds(30));
        long reserved = results.stream().filter(r -> r.value().contains("\"RESERVED\"")).count();
        assertThat(reserved).isEqualTo(10);
        assertThat(balance()).isEqualByComparingTo("0.00");
    }

    private BetPlaced betPlaced(UUID betId, String stake) {
        return new BetPlaced(UUID.randomUUID(), Instant.now(), betId, user, "m-1", "s-1", new BigDecimal(stake), new BigDecimal("2.00"));
    }

    private boolean isReservationFor(ConsumerRecord<String, String> r, UUID betId) {
        return r.topic().equals(Topics.WALLET_RESERVATION) && betId.toString().equals(r.key());
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("SELECT balance FROM account WHERE user_id = ?", BigDecimal.class, user);
    }

    private int ledgerRows(String type) {
        return jdbc.queryForObject("SELECT count(*) FROM ledger_entry WHERE user_id = ? AND entry_type = ?", Integer.class, user, type);
    }
}
