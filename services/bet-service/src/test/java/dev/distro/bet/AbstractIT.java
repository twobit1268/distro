package dev.distro.bet;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "distro.outbox.relay-interval-ms=100")
@Testcontainers
@Import(AbstractIT.FakeOdds.class) // nested configs on a superclass are not auto-detected
abstract class AbstractIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    /** odds-service is the one dependency faked here; its side of the contract is tested in odds-service. */
    @TestConfiguration
    static class FakeOdds {
        @Bean
        @Primary
        FakePriceSource fakePriceSource() {
            return new FakePriceSource();
        }
    }
}
