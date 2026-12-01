package dev.distro.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FundsReservation(
        UUID eventId,
        Instant occurredAt,
        UUID betId,
        String userId,
        Outcome outcome,
        String reason,
        BigDecimal balance) implements DomainEvent {

    public enum Outcome { RESERVED, REJECTED }
}
