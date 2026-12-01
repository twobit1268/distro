package dev.distro.common;

import dev.distro.common.events.BetPlaced;
import dev.distro.common.events.FundsReservation;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.common.messaging.MalformedEventException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonCodecTest {

    @Test
    void roundTripsMoneyAndTimestampsExactly() {
        BetPlaced original = new BetPlaced(UUID.randomUUID(), Instant.parse("2026-11-30T18:01:00.123Z"),
                UUID.randomUUID(), "alice", "m-1", "s-1", new BigDecimal("10.10"), new BigDecimal("2.35"));

        BetPlaced decoded = JsonCodec.decode(JsonCodec.encode(original), BetPlaced.class);

        assertThat(decoded).isEqualTo(original);
    }

    @Test
    void writesTimestampsAsIsoStringsNotEpochNumbers() {
        String json = JsonCodec.encode(new FundsReservation(UUID.randomUUID(), Instant.parse("2026-11-30T18:00:00Z"),
                UUID.randomUUID(), "bob", FundsReservation.Outcome.RESERVED, null, BigDecimal.TEN));
        assertThat(json).contains("\"occurredAt\":\"2026-11-30T18:00:00Z\"");
    }

    @Test
    void ignoresFieldsItDoesNotKnow_soProducersCanAddFields() {
        String json = """
                {"eventId":"0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d","occurredAt":"2026-11-30T18:01:00Z",
                 "betId":"11111111-2222-4333-8444-555555555555","userId":"alice","marketId":"m","selectionId":"s",
                 "stake":1.00,"price":2.00,"channel":"mobile"}
                """;
        assertThat(JsonCodec.decode(json, BetPlaced.class).userId()).isEqualTo("alice");
    }

    @Test
    void reportsGarbageAsNonRetryable() {
        assertThatThrownBy(() -> JsonCodec.decode("{not json", BetPlaced.class))
                .isInstanceOf(MalformedEventException.class);
    }
}
