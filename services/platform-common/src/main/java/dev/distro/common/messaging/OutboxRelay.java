package dev.distro.common.messaging;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Transactional outbox, publish side.
 *
 * <p>Polls unpublished rows, sends them to Kafka, waits for the broker to acknowledge, then marks
 * them published. If the process dies after the send but before the commit, the rows are sent
 * again on restart. Delivery is therefore at-least-once, and every consumer de-duplicates on
 * {@code eventId} via {@link Inbox}.
 *
 * <p>{@code FOR UPDATE SKIP LOCKED} lets several replicas of a service run the relay at once
 * without sending the same row twice in the normal case.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final int batchSize;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate tx, int batchSize) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.tx = tx;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${distro.outbox.relay-interval-ms:200}")
    public void relayPending() {
        try {
            Integer sent;
            do {
                sent = tx.execute(status -> relayBatch());
            } while (sent != null && sent == batchSize);
        } catch (Exception e) {
            // Rows stay unpublished and are retried on the next tick. Logged, not rethrown,
            // so one Kafka outage does not kill the scheduler thread.
            log.warn("Outbox relay failed, will retry: {}", e.getMessage());
        }
    }

    private int relayBatch() {
        List<Row> rows = jdbc.query(
                "SELECT id, event_id, topic, message_key, payload FROM outbox_event "
                        + "WHERE published_at IS NULL ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED",
                (rs, i) -> new Row(rs.getLong("id"), rs.getString("event_id"), rs.getString("topic"),
                        rs.getString("message_key"), rs.getString("payload")),
                batchSize);
        if (rows.isEmpty()) {
            return 0;
        }
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>(rows.size());
        for (Row row : rows) {
            ProducerRecord<String, String> record = new ProducerRecord<>(row.topic(), row.key(), row.payload());
            record.headers().add("eventId", row.eventId().getBytes(StandardCharsets.UTF_8));
            sends.add(kafka.send(record));
        }
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            // Roll back so nothing is marked published that the broker may not have.
            throw new IllegalStateException("Kafka did not acknowledge outbox batch", e);
        }
        jdbc.batchUpdate("UPDATE outbox_event SET published_at = now() WHERE id = ?",
                rows.stream().map(r -> new Object[]{r.id()}).toList());
        return rows.size();
    }

    private record Row(long id, String eventId, String topic, String key, String payload) {
    }
}
