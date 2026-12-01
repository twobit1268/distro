package dev.distro.common.messaging;

import dev.distro.common.events.DomainEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox, write side.
 *
 * <p>Services never call Kafka directly from business code. They insert the event into their own
 * {@code outbox_event} table in the same database transaction as the state change. Either both
 * commit or neither does, so there is no window where the database says "bet accepted" but the
 * event was lost, or the event went out for a change that was rolled back.
 * {@link OutboxRelay} publishes the rows afterwards.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;

    public OutboxWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Must join the caller's transaction; an outbox write outside a transaction defeats the point. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, String key, DomainEvent event) {
        jdbc.update(
                "INSERT INTO outbox_event (event_id, topic, message_key, payload) VALUES (?, ?, ?, ?)",
                event.eventId(), topic, key, JsonCodec.encode(event));
    }
}
