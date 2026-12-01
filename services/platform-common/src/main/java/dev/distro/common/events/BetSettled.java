package dev.distro.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * @param payout total amount returned to the wallet: stake * price for a win, 0 for a loss.
 */
public record BetSettled(
        UUID eventId,
        Instant occurredAt,
        UUID betId,
        String userId,
        String marketId,
        Result result,
        BigDecimal stake,
        BigDecimal payout) implements DomainEvent {

    public enum Result { WON, LOST }
}
