package dev.distro.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Thin pass-through. The gateway holds no business rules; it gives the browser one origin and
 * turns the demo's "who am I" (a user id in the request) into the X-User-Id header the services
 * trust. A real system would take the user from a verified token at this point instead.
 */
@RestController
public class ProxyController {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final WebClient odds;
    private final WebClient bets;
    private final WebClient wallet;

    public ProxyController(WebClient.Builder builder,
                           @Value("${gateway.routes.odds}") String oddsUrl,
                           @Value("${gateway.routes.bets}") String betsUrl,
                           @Value("${gateway.routes.wallet}") String walletUrl) {
        this.odds = builder.clone().baseUrl(oddsUrl).build();
        this.bets = builder.clone().baseUrl(betsUrl).build();
        this.wallet = builder.clone().baseUrl(walletUrl).build();
    }

    @GetMapping("/api/markets")
    public Mono<ResponseEntity<String>> markets() {
        return forward(odds, HttpMethod.GET, "/markets", null, new HttpHeaders());
    }

    @PostMapping("/api/bets")
    public Mono<ResponseEntity<String>> placeBet(@RequestHeader("Idempotency-Key") String key,
                                                 @RequestParam String userId,
                                                 @RequestBody String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", key);
        headers.set("X-User-Id", userId);
        return forward(bets, HttpMethod.POST, "/bets", body, headers);
    }

    /** Query parameters are forwarded explicitly; the first version dropped `limit` (see bug log). */
    @GetMapping("/api/bets")
    public Mono<ResponseEntity<String>> history(@RequestParam String userId,
                                                @RequestParam(defaultValue = "50") int limit) {
        return forward(bets, HttpMethod.GET, "/bets?userId={u}&limit={l}", null, new HttpHeaders(), userId, limit);
    }

    @GetMapping("/api/wallet")
    public Mono<ResponseEntity<String>> account(@RequestParam String userId) {
        return forward(wallet, HttpMethod.GET, "/accounts/{u}", null, new HttpHeaders(), userId);
    }

    @GetMapping("/api/wallet/ledger")
    public Mono<ResponseEntity<String>> ledger(@RequestParam String userId,
                                               @RequestParam(defaultValue = "50") int limit) {
        return forward(wallet, HttpMethod.GET, "/accounts/{u}/ledger?limit={l}", null, new HttpHeaders(), userId, limit);
    }

    @PutMapping("/api/admin/selections/{selectionId}/price")
    public Mono<ResponseEntity<String>> setPrice(@PathVariable String selectionId, @RequestBody String body) {
        return forward(odds, HttpMethod.PUT, "/selections/{s}/price", body, new HttpHeaders(), selectionId);
    }

    @PostMapping("/api/admin/markets/{marketId}/settle")
    public Mono<ResponseEntity<String>> settle(@PathVariable String marketId, @RequestBody String body) {
        return forward(odds, HttpMethod.POST, "/markets/{m}/settle", body, new HttpHeaders(), marketId);
    }

    /** Relays status and body unchanged, including 4xx problem details, so the UI sees the real answer. */
    private Mono<ResponseEntity<String>> forward(WebClient client, HttpMethod method, String uri, String body,
                                                 HttpHeaders headers, Object... uriVars) {
        WebClient.RequestBodySpec spec = client.method(method).uri(uri, uriVars)
                .headers(h -> h.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON);
        WebClient.RequestHeadersSpec<?> request = body == null ? spec : spec.bodyValue(body);
        return request.exchangeToMono(resp -> resp.bodyToMono(String.class).defaultIfEmpty("")
                        .map(b -> ResponseEntity.status(resp.statusCode())
                                .contentType(resp.headers().contentType().orElse(MediaType.APPLICATION_JSON))
                                .body(b)))
                .timeout(TIMEOUT)
                .onErrorResume(e -> e instanceof WebClientRequestException || e instanceof java.util.concurrent.TimeoutException,
                        e -> Mono.just(ResponseEntity.status(502).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                                .body("{\"title\":\"Bad Gateway\",\"status\":502,\"detail\":\"Upstream unavailable\"}")));
    }
}
