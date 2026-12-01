package dev.distro.bet;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * bet-service's local record of which markets have settled, built from market.settled.
 *
 * <p>It used to hold prices too. That was removed after E2E testing showed bets being struck at
 * prices that had already moved; prices now come from {@link PriceSource} at placement time.
 * Settlement state is different: it only ever changes once, and the grading logic needs it inside
 * its own transaction, so a local copy is the right tool here.
 */
@Repository
public class MarketStateProjection {

    private final JdbcTemplate jdbc;

    public MarketStateProjection(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void markSettled(String marketId, String winningSelectionId) {
        jdbc.update("""
                INSERT INTO market_state (market_id, status, winning_selection_id) VALUES (?, 'SETTLED', ?)
                ON CONFLICT (market_id) DO UPDATE SET status = 'SETTLED', winning_selection_id = EXCLUDED.winning_selection_id
                """, marketId, winningSelectionId);
    }

    /** @return the winning selection if the market has settled. */
    public Optional<String> winnerOf(String marketId) {
        return jdbc.queryForList(
                "SELECT winning_selection_id FROM market_state WHERE market_id = ? AND status = 'SETTLED'",
                String.class, marketId).stream().findFirst();
    }
}
