package dev.distro.gateway;

import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.time.Duration;

@RestController
public class StreamController {

    private final LiveEventHub hub;

    public StreamController(LiveEventHub hub) {
        this.hub = hub;
    }

    /**
     * Server-Sent Events rather than WebSocket: traffic is one-way (server to browser),
     * EventSource reconnects by itself, and it is plain HTTP through any proxy or ingress.
     * The heartbeat stops idle proxies (nginx, ingress) from closing a quiet connection.
     */
    @GetMapping(path = "/api/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestParam String userId) {
        Flux<ServerSentEvent<String>> events = hub.stream(userId)
                .map(e -> ServerSentEvent.builder(e.json()).event(e.type()).build());
        Flux<ServerSentEvent<String>> heartbeat = Flux.interval(Duration.ofSeconds(15))
                .map(i -> ServerSentEvent.<String>builder().comment("keep-alive").build());
        Flux<ServerSentEvent<String>> hello = Flux.just(ServerSentEvent.builder("{}").event("ready").build());
        return Flux.concat(hello, Flux.merge(events, heartbeat));
    }
}
