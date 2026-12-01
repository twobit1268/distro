package dev.distro.common.messaging;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Idempotent consumer ("inbox") support.
 *
 * <p>Kafka delivers at-least-once, and the outbox relay can also resend. Every handler calls
 * {@link #firstDelivery} inside its own transaction before doing anything else. The insert and the
 * business change commit together, so a redelivered event finds its row already present and is
 * skipped. The primary key does the work; there is no "check, then insert" race.
 */
public class Inbox {

    private final JdbcTemplate jdbc;

    public Inbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this consumer has never processed this event before. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstDelivery(UUID eventId, String consumer) {
        return jdbc.update(
                "INSERT INTO processed_event (event_id, consumer) VALUES (?, ?) ON CONFLICT DO NOTHING",
                eventId, consumer) == 1;
    }
}
