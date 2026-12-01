package dev.distro.gateway;

/**
 * One message on the UI stream.
 *
 * @param type   SSE event name the browser listens for (odds, bet, balance, market)
 * @param userId null for broadcast events (odds, market); set for per-user events
 * @param json   the event body exactly as it came off Kafka
 */
public record LiveEvent(String type, String userId, String json) {

    public boolean visibleTo(String user) {
        return userId == null || userId.equals(user);
    }
}
