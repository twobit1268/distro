package dev.distro.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Read-side notification for the UI. Nothing makes business decisions from this topic. */
public record BetStatusChanged(
        UUID eventId,
        Instant occurredAt,
        UUID betId,
        String userId,
        String status,
        BigDecimal price,
        BigDecimal payout,
        String reason) implements DomainEvent {
}
