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

/** The transactional half of placement; {@link BetService} wraps it with the price lookup and race handling. */
@Component
class BetPlacement {

    private final BetRepository bets;
    private final MarketStateProjection markets;
    private final OutboxWriter outbox;
    private final Clock clock;

    BetPlacement(BetRepository bets, MarketStateProjection markets, OutboxWriter outbox, Clock clock) {
        this.bets = bets;
        this.markets = markets;
        this.outbox = outbox;
        this.clock = clock;
    }

    /** A retry of a bet we already hold is answered without calling odds-service at all. */
    @Transactional(readOnly = true)
    public Optional<PlacementResult> existing(PlaceBetCommand cmd) {
        return bets.findById(cmd.betId()).map(b -> replayOrConflict(b, cmd));
    }

    @Transactional
    public PlacementResult place(PlaceBetCommand cmd, PriceSource.Quote quote) {
        Optional<Bet> existing = bets.findById(cmd.betId());
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), cmd);
        }
        if (!quote.open() || markets.winnerOf(quote.marketId()).isPresent()) {
            return new PlacementResult.Refused("MARKET_CLOSED", "Market " + quote.marketId() + " has settled");
        }

        // The re-validation step: the price the user saw against the price right now.
        PriceChangePolicy.Decision decision = cmd.policy().decide(cmd.quotedPrice(), quote.price());
        if (!decision.accepted()) {
            return new PlacementResult.PriceChanged(cmd.quotedPrice(), quote.price());
        }

        Instant now = Instant.now(clock);
        Bet bet = new Bet(cmd.betId(), cmd.userId(), quote.marketId(), cmd.selectionId(), cmd.stake(),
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
