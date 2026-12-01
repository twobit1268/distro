package dev.distro.bet;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory stand-in for odds-service in integration tests. */
public class FakePriceSource implements PriceSource {

    private final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    private volatile boolean down;

    public void set(String marketId, String selectionId, String price) {
        Quote old = quotes.get(selectionId);
        long version = old == null ? 1 : old.version() + 1;
        quotes.put(selectionId, new Quote(selectionId, marketId, new BigDecimal(price), version, true));
    }

    public void down(boolean down) {
        this.down = down;
    }

    @Override
    public Optional<Quote> currentPrice(String selectionId) {
        if (down) {
            throw new PriceUnavailableException("simulated outage", null);
        }
        return Optional.ofNullable(quotes.get(selectionId));
    }
}
