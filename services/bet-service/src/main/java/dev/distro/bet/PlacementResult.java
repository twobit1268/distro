package dev.distro.bet;

import java.math.BigDecimal;

/** Every way a placement can end. A sealed type so the controller must handle each case. */
public sealed interface PlacementResult {

    /** New bet created (PENDING until the wallet answers). */
    record Placed(Bet bet, boolean priceMoved) implements PlacementResult {
    }

    /** Same idempotency key and same request seen before; the original bet is returned. */
    record Replayed(Bet bet) implements PlacementResult {
    }

    /** The quote is stale and the bettor's policy does not allow the new price. Nothing is stored. */
    record PriceChanged(BigDecimal quotedPrice, BigDecimal currentPrice) implements PlacementResult {
    }

    /** Placement refused for a business reason (market closed, unknown selection). Nothing is stored. */
    record Refused(String code, String message) implements PlacementResult {
    }

    /** The idempotency key was reused for a different bet. */
    record KeyConflict(Bet existing) implements PlacementResult {
    }
}
