package dev.distro.bet;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Where bet-service gets the price to strike a bet at.
 *
 * <p>The first version read a local projection of odds.changed. E2E testing showed a bet could be
 * accepted at a price odds-service had withdrawn a few hundred milliseconds earlier (the outbox →
 * Kafka → projection delay). The decision to strike a bet now asks the source of truth.
 * See "Bug 3" in docs/HOW_IT_WORKS.md.
 */
public interface PriceSource {

    /**
     * @return empty if the selection does not exist
     * @throws PriceUnavailableException if the source cannot answer in time; callers must fail
     *                                   closed (refuse the bet), never fall back to a guess
     */
    Optional<Quote> currentPrice(String selectionId);

    record Quote(String selectionId, String marketId, BigDecimal price, long version, boolean open) {
    }

    class PriceUnavailableException extends RuntimeException {
        public PriceUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
