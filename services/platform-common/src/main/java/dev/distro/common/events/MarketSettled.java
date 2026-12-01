package dev.distro.common.events;

import java.time.Instant;
import java.util.UUID;

public record MarketSettled(
        UUID eventId,
        Instant occurredAt,
        String marketId,
        String winningSelectionId) implements DomainEvent {
}
