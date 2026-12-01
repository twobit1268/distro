package dev.distro.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.common.messaging.MalformedEventException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * Bridges Kafka to every connected browser.
 *
 * <p>The consumer group id includes a random suffix (see application.yml), so every gateway
 * replica gets every message. With a shared group, Kafka would split partitions across replicas
 * and each browser would only see the odds that happened to land on its replica.
 * It starts from the latest offset: the UI loads a REST snapshot on connect and the stream only
 * has to carry what changes afterwards.
 */
@Component
public class LiveEventHub {

    private static final Logger log = LoggerFactory.getLogger(LiveEventHub.class);

    /**
     * Multicast with a bounded buffer per subscriber. A slow browser drops its own events
     * (and resyncs on reconnect) instead of applying back-pressure to the Kafka consumer,
     * which would stall everyone.
     */
    private final Sinks.Many<LiveEvent> sink = Sinks.many().multicast().directBestEffort();

    @KafkaListener(
            topics = {Topics.ODDS_CHANGED, Topics.MARKET_SETTLED, Topics.BET_STATUS, Topics.BALANCE_CHANGED},
            groupId = "${gateway.stream.group-id}",
            properties = {"auto.offset.reset=latest"})
    public void onEvent(String payload, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        LiveEvent event;
        try {
            event = toLiveEvent(topic, payload);
        } catch (MalformedEventException e) {
            log.warn("Dropping unreadable event from {}: {}", topic, e.getMessage());
            return;
        }
        sink.tryEmitNext(event);
    }

    public Flux<LiveEvent> stream(String userId) {
        return sink.asFlux().filter(e -> e.visibleTo(userId));
    }

    /** Visible for tests. */
    void publish(LiveEvent event) {
        sink.tryEmitNext(event);
    }

    static LiveEvent toLiveEvent(String topic, String payload) {
        JsonNode node = JsonCodec.decode(payload, JsonNode.class);
        return switch (topic) {
            case Topics.ODDS_CHANGED -> new LiveEvent("odds", null, payload);
            case Topics.MARKET_SETTLED -> new LiveEvent("market", null, payload);
            case Topics.BET_STATUS -> new LiveEvent("bet", node.path("userId").asText(), payload);
            case Topics.BALANCE_CHANGED -> new LiveEvent("balance", node.path("userId").asText(), payload);
            default -> throw new IllegalArgumentException("Unexpected topic " + topic);
        };
    }
}
