package dev.distro.bet;

import dev.distro.common.events.BetPlaced;
import dev.distro.common.events.BetStatusChanged;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.OutboxWriter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** The transactional half of placement; {@link BetService} wraps it to handle insert races. */
@Component
class BetPlacement {

    private final BetRepository bets;
    private final PriceProjection prices;
    private final OutboxWriter outbox;
    private final Clock clock;

    BetPlacement(BetRepository bets, PriceProjection prices, OutboxWriter outbox, Clock clock) {
        this.bets = bets;
        this.prices = prices;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public PlacementResult place(PlaceBetCommand cmd) {
        Optional<Bet> existing = bets.findById(cmd.betId());
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), cmd);
        }

        Optional<PriceProjection.CurrentPrice> current = prices.currentPrice(cmd.selectionId());
        if (current.isEmpty()) {
            return new PlacementResult.Refused("UNKNOWN_SELECTION", "No price for selection " + cmd.selectionId());
        }
        PriceProjection.CurrentPrice price = current.get();
        if (price.settled()) {
            return new PlacementResult.Refused("MARKET_CLOSED", "Market " + price.marketId() + " has settled");
        }

        // The re-validation step: compare the price the user saw with the price now.
        PriceChangePolicy.Decision decision = cmd.policy().decide(cmd.quotedPrice(), price.price());
        if (!decision.accepted()) {
            return new PlacementResult.PriceChanged(cmd.quotedPrice(), price.price());
        }

        Instant now = Instant.now(clock);
        Bet bet = new Bet(cmd.betId(), cmd.userId(), price.marketId(), cmd.selectionId(), cmd.stake(),
                cmd.quotedPrice(), decision.price(), now);
        // saveAndFlush so a concurrent insert of the same key fails here, inside this call,
        // where BetService can catch it.
        bets.saveAndFlush(bet);

        outbox.append(Topics.BET_PLACED, bet.getId().toString(), new BetPlaced(UUID.randomUUID(), now,
                bet.getId(), bet.getUserId(), bet.getMarketId(), bet.getSelectionId(), bet.getStake(), bet.getPrice()));
        outbox.append(Topics.BET_STATUS, bet.getId().toString(), new BetStatusChanged(UUID.randomUUID(), now,
                bet.getId(), bet.getUserId(), BetStatus.PENDING.name(), bet.getPrice(), null,
                decision.priceMoved() ? "Price moved from " + cmd.quotedPrice() + " to " + bet.getPrice() : null));
        return new PlacementResult.Placed(bet, decision.priceMoved());
    }

    @Transactional(readOnly = true)
    public PlacementResult replayAfterRace(PlaceBetCommand cmd) {
        return bets.findById(cmd.betId())
                .map(b -> replayOrConflict(b, cmd))
                .orElseThrow(() -> new IllegalStateException("Duplicate key reported but bet " + cmd.betId() + " not found"));
    }

    private static PlacementResult replayOrConflict(Bet bet, PlaceBetCommand cmd) {
        return bet.sameRequestAs(cmd.userId(), cmd.selectionId(), cmd.stake(), cmd.quotedPrice())
                ? new PlacementResult.Replayed(bet)
                : new PlacementResult.KeyConflict(bet);
    }
}
