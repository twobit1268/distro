package dev.distro.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Read-side notification for the UI, emitted after every ledger entry. */
public record BalanceChanged(
        UUID eventId,
        Instant occurredAt,
        String userId,
        BigDecimal balance,
        BigDecimal delta,
        String reason,
        String reference) implements DomainEvent {
}
