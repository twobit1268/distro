package dev.distro.odds;

import dev.distro.common.events.DomainEvent;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.common.messaging.OutboxWriter;
import dev.distro.contracts.EventContracts;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Producer-side contract test: drives the real OddsService and checks what it writes to the
 * outbox (exactly what the relay will publish) against the published schemas.
 */
class OddsEventsContractTest {

    private final List<Object[]> published = new ArrayList<>();
    private final OutboxWriter capturingOutbox = new OutboxWriter(null) {
        @Override
        public void append(String topic, String key, DomainEvent event) {
            published.add(new Object[]{topic, key, JsonCodec.encode(event)});
        }
    };

    private final MarketRepository markets = mock(MarketRepository.class);
    private final SelectionRepository selections = mock(SelectionRepository.class);
    private final OddsService service = new OddsService(markets, selections, capturingOutbox,
            Clock.fixed(Instant.parse("2026-11-30T18:00:00Z"), ZoneOffset.UTC));

    @Test
    void oddsChangedHonoursContract() {
        Market market = market("m-1", "s-1", "s-2");
        when(selections.findByIdForUpdate(anyString())).thenReturn(Optional.of(market.getSelections().get(0)));

        service.changePrice("s-1", new BigDecimal("2.40"));

        assertThat(published).hasSize(1);
        assertThat(published.get(0)[0]).isEqualTo(Topics.ODDS_CHANGED);
        assertThat(published.get(0)[1]).as("keyed by market for ordering").isEqualTo("m-1");
        EventContracts.assertHonours(Topics.ODDS_CHANGED, (String) published.get(0)[2]);
    }

    @Test
    void marketSettledHonoursContract() {
        when(markets.findByIdForUpdate("m-1")).thenReturn(Optional.of(market("m-1", "s-1", "s-2")));

        service.settle("m-1", "s-2");

        assertThat(published.get(0)[0]).isEqualTo(Topics.MARKET_SETTLED);
        EventContracts.assertHonours(Topics.MARKET_SETTLED, (String) published.get(0)[2]);
    }

    /** Builds entities without a database; they have no public constructors on purpose. */
    static Market market(String id, String... selectionIds) {
        Market m = instantiate(Market.class);
        ReflectionTestUtils.setField(m, "id", id);
        ReflectionTestUtils.setField(m, "status", MarketStatus.OPEN);
        for (String sid : selectionIds) {
            Selection s = instantiate(Selection.class);
            ReflectionTestUtils.setField(s, "id", sid);
            ReflectionTestUtils.setField(s, "market", m);
            ReflectionTestUtils.setField(s, "price", new BigDecimal("2.00"));
            ReflectionTestUtils.setField(s, "version", 1L);
            m.getSelections().add(s);
        }
        return m;
    }

    private static <T> T instantiate(Class<T> type) {
        try {
            Constructor<T> c = type.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
