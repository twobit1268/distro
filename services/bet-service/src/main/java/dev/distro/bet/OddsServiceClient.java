package dev.distro.bet;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;

/** HTTP client for odds-service's GET /selections/{id}. Short timeouts: a bet slip should not hang. */
@Component
public class OddsServiceClient implements PriceSource {

    private final RestClient http;

    @Autowired
    public OddsServiceClient(RestClient.Builder builder,
                             @Value("${odds.url}") String baseUrl,
                             @Value("${odds.timeout:PT1S}") Duration timeout) {
        this(builder.baseUrl(baseUrl).requestFactory(withTimeouts(timeout)).build());
    }

    /** For tests: a RestClient bound to a mock server. */
    OddsServiceClient(RestClient http) {
        this.http = http;
    }

    private static SimpleClientHttpRequestFactory withTimeouts(Duration timeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        return factory;
    }

    @Override
    public Optional<Quote> currentPrice(String selectionId) {
        try {
            SelectionQuote q = http.get().uri("/selections/{id}", selectionId).retrieve().body(SelectionQuote.class);
            if (q == null) {
                throw new PriceUnavailableException("Empty quote for " + selectionId, null);
            }
            return Optional.of(new Quote(q.selectionId(), q.marketId(), q.price(), q.version(), "OPEN".equals(q.marketStatus())));
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                return Optional.empty();
            }
            throw new PriceUnavailableException("odds-service refused quote: " + e.getStatusCode(), e);
        } catch (RestClientException e) {
            throw new PriceUnavailableException("odds-service unavailable: " + e.getMessage(), e);
        }
    }

    /** Wire shape of odds-service's answer; contract in event-contracts (odds-api.selection). */
    record SelectionQuote(String selectionId, String marketId, BigDecimal price, long version, String marketStatus) {
    }
}
