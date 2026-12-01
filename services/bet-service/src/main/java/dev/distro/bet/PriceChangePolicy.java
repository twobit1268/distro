package dev.distro.bet;

import java.math.BigDecimal;

/**
 * What the bettor agreed to if the price moves between quote and placement. Exchanges and
 * sportsbooks offer the same three choices.
 */
public enum PriceChangePolicy {
    /** Only the exact quoted price is acceptable. */
    NONE,
    /** Accept if the price moved in the bettor's favour (higher decimal odds); reject if it shortened. */
    HIGHER,
    /** Accept whatever the current price is. */
    ANY;

    public Decision decide(BigDecimal quoted, BigDecimal current) {
        int cmp = current.compareTo(quoted);
        if (cmp == 0) {
            return Decision.accept(current, false);
        }
        return switch (this) {
            case NONE -> Decision.reject(current);
            case HIGHER -> cmp > 0 ? Decision.accept(current, true) : Decision.reject(current);
            case ANY -> Decision.accept(current, true);
        };
    }

    /**
     * @param price      the price the bet will be struck at (always the current one when accepted:
     *                   a bettor is never given a price the book is no longer offering)
     * @param priceMoved true if the quote was stale
     */
    public record Decision(boolean accepted, BigDecimal price, boolean priceMoved) {
        static Decision accept(BigDecimal price, boolean moved) {
            return new Decision(true, price, moved);
        }

        static Decision reject(BigDecimal current) {
            return new Decision(false, current, true);
        }
    }
}
