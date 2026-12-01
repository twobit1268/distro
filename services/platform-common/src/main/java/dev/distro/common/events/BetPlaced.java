package dev.distro.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BetPlaced(
        UUID eventId,
        Instant occurredAt,
        UUID betId,
        String userId,
        String marketId,
        String selectionId,
        BigDecimal stake,
        BigDecimal price) implements DomainEvent {
}
