package dev.distro.common.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Common shape of every event. {@code eventId} is what consumers de-duplicate on,
 * so a producer must never reuse one, and a redelivered message always carries the same one.
 */
public interface DomainEvent {
    UUID eventId();

    Instant occurredAt();
}
