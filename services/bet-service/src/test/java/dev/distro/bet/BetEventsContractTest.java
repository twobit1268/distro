package dev.distro.bet;

import dev.distro.common.events.DomainEvent;
import dev.distro.common.events.FundsReservation;
import dev.distro.common.events.MarketSettled;
import dev.distro.common.events.OddsChanged;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.common.messaging.OutboxWriter;
import dev.distro.contracts.EventContracts;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * bet-service sits in the middle of the saga, so it has both kinds of contract test:
 * what it produces must match the schema, and the canonical examples of what it consumes must
 * decode into the fields it relies on.
 */
class BetEventsContractTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T18:00:00Z"), ZoneOffset.UTC);

    record Published(String topic, String key, String json) {
    }

    static class CapturingOutbox extends OutboxWriter {
        final List<Published> events = new ArrayList<>();

        CapturingOutbox() {
            super(null);
        }

        @Override
        public void append(String topic, String key, DomainEvent event) {
            events.add(new Published(topic, key, JsonCodec.encode(event)));
        }
    }

    @Nested
    class Produces {

        final CapturingOutbox outbox = new CapturingOutbox();
        final BetRepository bets = mock(BetRepository.class);
        final MarketStateProjection markets = mock(MarketStateProjection.class);

        @Test
        void betPlacedAndPendingStatus() {
            when(bets.findById(any())).thenReturn(Optional.empty());
            when(markets.winnerOf("m-1")).thenReturn(Optional.empty());
            BetPlacement placement = new BetPlacement(bets, markets, outbox, CLOCK);

            placement.place(new PlaceBetCommand(UUID.randomUUID(), "alice", "s-1", new BigDecimal("5.00"),
                    new BigDecimal("2.00"), PriceChangePolicy.HIGHER),
                    new PriceSource.Quote("s-1", "m-1", new BigDecimal("2.20"), 3, true));

            assertThat(outbox.events).extracting(Published::topic).containsExactly(Topics.BET_PLACED, Topics.BET_STATUS);
            outbox.events.forEach(p -> EventContracts.assertHonours(p.topic(), p.json()));
        }

        @Test
        void betSettledAndFinalStatus_forWinAndLoss() {
            Settlement settlement = new Settlement(outbox, CLOCK);
            Bet winner = BetTest.bet("4.00", "3.10");
            winner.accept(CLOCK.instant());
            Bet loser = BetTest.bet("4.00", "3.10");
            loser.accept(CLOCK.instant());

            settlement.grade(winner, "s-home");
            settlement.grade(loser, "s-away");

            assertThat(outbox.events).extracting(Published::topic)
                    .containsExactly(Topics.BET_SETTLED, Topics.BET_STATUS, Topics.BET_SETTLED, Topics.BET_STATUS);
            outbox.events.forEach(p -> EventContracts.assertHonours(p.topic(), p.json()));
            assertThat(outbox.events.get(0).json()).contains("\"payout\":12.40");
        }
    }

    @Nested
    class Consumes {

        @Test
        void oddsChangedExample() {
            OddsChanged e = JsonCodec.decode(EventContracts.example(Topics.ODDS_CHANGED), OddsChanged.class);
            assertThat(e.selectionId()).isNotBlank();
            assertThat(e.marketId()).isNotBlank();
            assertThat(e.price()).isPositive();
            assertThat(e.version()).isPositive();
        }

        @Test
        void marketSettledExample() {
            MarketSettled e = JsonCodec.decode(EventContracts.example(Topics.MARKET_SETTLED), MarketSettled.class);
            assertThat(e.eventId()).isNotNull();
            assertThat(e.winningSelectionId()).isNotBlank();
        }

        @Test
        void walletReservationExample() {
            FundsReservation e = JsonCodec.decode(EventContracts.example(Topics.WALLET_RESERVATION), FundsReservation.class);
            assertThat(e.eventId()).isNotNull();
            assertThat(e.betId()).isNotNull();
            assertThat(e.outcome()).isNotNull();
        }
    }
}
