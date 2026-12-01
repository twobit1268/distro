package dev.distro.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * @param version monotonically increasing per selection. Consumers keep the highest version they
 *                have seen and ignore anything older, which makes this event safe to replay and
 *                safe to receive out of order.
 */
public record OddsChanged(
        UUID eventId,
        Instant occurredAt,
        String marketId,
        String selectionId,
        BigDecimal previousPrice,
        BigDecimal price,
        long version) implements DomainEvent {
}
