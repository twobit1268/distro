package dev.distro.odds;

import dev.distro.common.events.Topics;
import dev.distro.contracts.testing.TopicProbe;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression test: every other IT turns the simulator off, which once hid a crash in its
 * constructor that only showed up when the real container started. This one boots with it on.
 */
@TestPropertySource(properties = {"odds.simulator.enabled=true", "odds.simulator.interval-ms=100",
        "odds.simulator.initial-delay-ms=0"})
class OddsSimulatorStartupIT extends AbstractIT {

    @Autowired
    OddsSimulator simulator;

    @Test
    void simulatorStartsAndPublishesPriceMoves() {
        assertThat(simulator).isNotNull();
        try (TopicProbe probe = new TopicProbe(KAFKA.getBootstrapServers(), Topics.ODDS_CHANGED)) {
            // Seed events have version 1; anything at version 2+ came from the simulator.
            probe.await(r -> !r.value().contains("\"version\":1,") && !r.value().endsWith("\"version\":1}"), 3, Duration.ofSeconds(30));
        }
    }
}
