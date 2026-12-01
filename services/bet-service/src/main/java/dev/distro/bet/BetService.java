package dev.distro.bet;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class BetService {

    private final BetPlacement placement;
    private final PriceSource prices;
    private final BetRepository bets;

    BetService(BetPlacement placement, PriceSource prices, BetRepository bets) {
        this.placement = placement;
        this.prices = prices;
        this.bets = bets;
    }

    public PlacementResult place(PlaceBetCommand cmd) {
        Optional<PlacementResult> replay = placement.existing(cmd);
        if (replay.isPresent()) {
            return replay.get();
        }

        // Ask for the price outside any database transaction: no row locks or pooled connection
        // are held while waiting on another service.
        PriceSource.Quote quote;
        try {
            Optional<PriceSource.Quote> q = prices.currentPrice(cmd.selectionId());
            if (q.isEmpty()) {
                return new PlacementResult.Refused("UNKNOWN_SELECTION", "No such selection " + cmd.selectionId());
            }
            quote = q.get();
        } catch (PriceSource.PriceUnavailableException e) {
            // Fail closed. Striking a bet at an unverified price is the bug this design exists to prevent.
            return new PlacementResult.Refused("PRICE_UNAVAILABLE", "Prices are temporarily unavailable; try again");
        }

        // Two requests with the same idempotency key can both get past existing() and race to
        // insert. The primary key lets exactly one win; the loser's transaction rolls back and is
        // answered from a fresh transaction with the winner's bet.
        try {
            return placement.place(cmd, quote);
        } catch (DataIntegrityViolationException duplicateKey) {
            return placement.replayAfterRace(cmd);
        }
    }

    public List<Bet> history(String userId, int limit) {
        return bets.findByUserIdOrderByCreatedAtDesc(userId, Limit.of(limit));
    }

    public Optional<Bet> find(UUID id) {
        return bets.findById(id);
    }
}
