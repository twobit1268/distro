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
    private final BetRepository bets;

    BetService(BetPlacement placement, BetRepository bets) {
        this.placement = placement;
        this.bets = bets;
    }

    /**
     * Two requests with the same idempotency key can both pass the "does it exist?" check and race
     * to insert. The primary key lets exactly one win; the loser's transaction fails and is rolled
     * back, and we answer it in a fresh transaction with the winner's bet. Checking first and
     * relying on the constraint second is what makes this correct. The check alone is not.
     */
    public PlacementResult place(PlaceBetCommand cmd) {
        try {
            return placement.place(cmd);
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
