package dev.distro.bet;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * bet-service's local, read-only copy of prices and market state, built from odds.changed and
 * market.settled.
 *
 * <p>Why a projection rather than an HTTP call to odds-service on every bet: placement keeps
 * working if odds-service is slow or down, and there is no cross-service call on the hot path.
 * The cost is that the copy can lag the source by the consumer lag (normally milliseconds).
 * HOW_IT_WORKS.md discusses that trade-off.
 */
@Repository
public class PriceProjection {

    private final JdbcTemplate jdbc;

    public PriceProjection(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Applies a price only if it is newer than what we hold. Duplicate, replayed or out-of-order
     * events are therefore harmless without any inbox bookkeeping.
     *
     * @return true if the projection changed
     */
    public boolean applyPrice(String selectionId, String marketId, BigDecimal price, long version) {
        return jdbc.update("""
                INSERT INTO selection_price (selection_id, market_id, price, version)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (selection_id) DO UPDATE
                   SET price = EXCLUDED.price, version = EXCLUDED.version, updated_at = now()
                 WHERE selection_price.version < EXCLUDED.version
                """, selectionId, marketId, price, version) == 1;
    }

    public void markSettled(String marketId, String winningSelectionId) {
        jdbc.update("""
                INSERT INTO market_state (market_id, status, winning_selection_id) VALUES (?, 'SETTLED', ?)
                ON CONFLICT (market_id) DO UPDATE SET status = 'SETTLED', winning_selection_id = EXCLUDED.winning_selection_id
                """, marketId, winningSelectionId);
    }

    public Optional<CurrentPrice> currentPrice(String selectionId) {
        return jdbc.query("""
                SELECT p.selection_id, p.market_id, p.price, p.version, m.winning_selection_id,
                       COALESCE(m.status, 'OPEN') AS status
                  FROM selection_price p LEFT JOIN market_state m ON m.market_id = p.market_id
                 WHERE p.selection_id = ?
                """, (rs, i) -> new CurrentPrice(rs.getString("selection_id"), rs.getString("market_id"),
                rs.getBigDecimal("price"), rs.getLong("version"), "SETTLED".equals(rs.getString("status"))),
                selectionId).stream().findFirst();
    }

    /** @return the winning selection if the market has settled. */
    public Optional<String> winnerOf(String marketId) {
        return jdbc.queryForList(
                "SELECT winning_selection_id FROM market_state WHERE market_id = ? AND status = 'SETTLED'",
                String.class, marketId).stream().findFirst();
    }

    public record CurrentPrice(String selectionId, String marketId, BigDecimal price, long version, boolean settled) {
    }
}
