package dev.distro.bet;

import dev.distro.contracts.EventContracts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Consumer side of the odds-service HTTP contract: the canonical example must map onto a Quote,
 * and every failure mode must surface as "unavailable" (fail closed) or "unknown", never as a price.
 */
class OddsServiceClientTest {

    MockRestServiceServer server;
    OddsServiceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new OddsServiceClient(builder.baseUrl("http://odds").build());
    }

    @Test
    void mapsTheContractExample() {
        server.expect(requestTo("http://odds/selections/s-1001-home"))
                .andRespond(withSuccess(EventContracts.example("odds-api.selection"), MediaType.APPLICATION_JSON));
        PriceSource.Quote q = client.currentPrice("s-1001-home").orElseThrow();
        assertThat(q.price()).isEqualByComparingTo("2.25");
        assertThat(q.marketId()).isEqualTo("m-1001");
        assertThat(q.open()).isTrue();
    }

    @Test
    void unknownSelectionIsEmpty() {
        server.expect(requestTo("http://odds/selections/x")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThat(client.currentPrice("x")).isEmpty();
    }

    @Test
    void serverErrorIsUnavailable() {
        server.expect(requestTo("http://odds/selections/x")).andRespond(withServerError());
        assertThatThrownBy(() -> client.currentPrice("x")).isInstanceOf(PriceSource.PriceUnavailableException.class);
    }

    @Test
    void settledMarketIsNotOpen() {
        server.expect(requestTo("http://odds/selections/s"))
                .andRespond(withSuccess(EventContracts.example("odds-api.selection").replace("\"OPEN\"", "\"SETTLED\""),
                        MediaType.APPLICATION_JSON));
        assertThat(client.currentPrice("s").orElseThrow().open()).isFalse();
    }
}
