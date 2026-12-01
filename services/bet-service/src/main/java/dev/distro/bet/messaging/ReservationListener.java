package dev.distro.bet.messaging;

import dev.distro.bet.Bet;
import dev.distro.bet.BetRepository;
import dev.distro.bet.MarketStateProjection;
import dev.distro.bet.Settlement;
import dev.distro.common.events.BetStatusChanged;
import dev.distro.common.events.FundsReservation;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.Inbox;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.common.messaging.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** Second half of the placement saga: the wallet's answer decides ACCEPTED or REJECTED. */
@Component
public class ReservationListener {

    private static final Logger log = LoggerFactory.getLogger(ReservationListener.class);
    static final String CONSUMER = "bet-service.wallet-reservation";

    private final BetRepository bets;
    private final MarketStateProjection markets;
    private final Settlement settlement;
    private final OutboxWriter outbox;
    private final Inbox inbox;
    private final Clock clock;

    public ReservationListener(BetRepository bets, MarketStateProjection markets, Settlement settlement,
                               OutboxWriter outbox, Inbox inbox, Clock clock) {
        this.bets = bets;
        this.markets = markets;
        this.settlement = settlement;
        this.outbox = outbox;
        this.inbox = inbox;
        this.clock = clock;
    }

    @KafkaListener(topics = Topics.WALLET_RESERVATION, groupId = "bet-service")
    @Transactional
    public void onReservation(String payload) {
        FundsReservation e = JsonCodec.decode(payload, FundsReservation.class);
        if (!inbox.firstDelivery(e.eventId(), CONSUMER)) {
            return;
        }
        Bet bet = bets.findByIdForUpdate(e.betId()).orElse(null);
        if (bet == null) {
            // Should be impossible: the bet row commits before bet.placed is relayed. Fail loudly
            // so the record retries, then lands on the DLT for a human if it never resolves.
            throw new IllegalStateException("Reservation for unknown bet " + e.betId());
        }
        Instant now = Instant.now(clock);
        boolean changed = e.outcome() == FundsReservation.Outcome.RESERVED ? bet.accept(now) : bet.reject(e.reason(), now);
        if (!changed) {
            log.info("Ignoring reservation {} for bet {} in status {}", e.outcome(), bet.getId(), bet.getStatus());
            return;
        }
        outbox.append(Topics.BET_STATUS, bet.getId().toString(), new BetStatusChanged(UUID.randomUUID(), now,
                bet.getId(), bet.getUserId(), bet.getStatus().name(), bet.getPrice(), null, bet.getRejectReason()));

        // The market may have settled while the stake reservation was in flight.
        if (bet.getStatus() == dev.distro.bet.BetStatus.ACCEPTED) {
            markets.winnerOf(bet.getMarketId()).ifPresent(winner -> settlement.grade(bet, winner));
        }
    }
}
