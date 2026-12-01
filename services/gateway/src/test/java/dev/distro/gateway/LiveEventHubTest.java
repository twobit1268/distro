package dev.distro.gateway;

import dev.distro.common.events.Topics;
import dev.distro.contracts.EventContracts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import reactor.test.StepVerifier;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class LiveEventHubTest {

    /** Consumer contract: the gateway must route every canonical example to the right SSE event. */
    @ParameterizedTest
    @CsvSource({
            "odds.changed, odds, ",
            "market.settled, market, ",
            "bet.status, bet, alice",
            "wallet.balance-changed, balance, alice"})
    void routesEachTopicToItsStreamEvent(String topic, String type, String user) {
        LiveEvent e = LiveEventHub.toLiveEvent(topic, EventContracts.example(topic));
        assertThat(e.type()).isEqualTo(type);
        assertThat(e.userId()).isEqualTo(user);
    }

    @Test
    void usersOnlySeeTheirOwnBetsButEveryoneSeesOdds() {
        LiveEventHub hub = new LiveEventHub();
        StepVerifier.create(hub.stream("bob").take(2))
                .then(() -> {
                    hub.publish(LiveEventHub.toLiveEvent(Topics.BET_STATUS, EventContracts.example(Topics.BET_STATUS))); // alice's
                    hub.publish(LiveEventHub.toLiveEvent(Topics.ODDS_CHANGED, EventContracts.example(Topics.ODDS_CHANGED)));
                    hub.publish(new LiveEvent("balance", "bob", "{}"));
                })
                .assertNext(e -> assertThat(e.type()).isEqualTo("odds"))
                .assertNext(e -> assertThat(e.userId()).isEqualTo("bob"))
                .expectComplete()
                .verify(Duration.ofSeconds(5));
    }
}
