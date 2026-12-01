package dev.distro.contracts;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Guards the contracts themselves: every example must satisfy its own schema. */
class EventContractsTest {

    @ParameterizedTest
    @ValueSource(strings = {"odds.changed", "market.settled", "bet.placed", "wallet.reservation",
            "bet.settled", "bet.status", "wallet.balance-changed", "odds-api.selection"})
    void everyExampleHonoursItsSchema(String topic) {
        assertThat(EventContracts.violations(topic, EventContracts.example(topic))).isEmpty();
    }

    @Test
    void rejectedReservationMustCarryAReason() {
        String json = """
                {"eventId":"1b2c3d4e-5f6a-4b7c-8d9e-0f1a2b3c4d5e","occurredAt":"2026-11-30T18:01:01Z",
                 "betId":"11111111-2222-4333-8444-555555555555","userId":"alice","outcome":"REJECTED","balance":5}
                """;
        assertThat(EventContracts.violations("wallet.reservation", json)).isNotEmpty();
    }

    @Test
    void stringlyTypedMoneyIsRejected() {
        String json = EventContracts.example("bet.placed").replace("\"stake\":10.00", "\"stake\":\"10.00\"");
        assertThat(EventContracts.violations("bet.placed", json)).isNotEmpty();
    }
}
