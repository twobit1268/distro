package dev.distro.odds;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stands in for a trading feed: every tick it nudges one random open selection by a few percent.
 * Disabled in tests and E2E runs that need prices to stay put (they move prices explicitly instead).
 */
@Component
@ConditionalOnProperty(name = "odds.simulator.enabled", havingValue = "true")
public class OddsSimulator {

    private static final Logger log = LoggerFactory.getLogger(OddsSimulator.class);

    private final OddsService odds;
    private final SelectionRepository selections;

    public OddsSimulator(OddsService odds, SelectionRepository selections) {
        this.odds = odds;
        this.selections = selections;
    }

    @Scheduled(fixedDelayString = "${odds.simulator.interval-ms:3000}", initialDelayString = "${odds.simulator.initial-delay-ms:5000}")
    public void tick() {
        // ThreadLocalRandom, not RandomGenerator.getDefault(): the latter looks the algorithm up
        // through a ServiceLoader and threw at startup inside the container image, even though
        // it worked on the dev JDK. See the bug log in docs/HOW_IT_WORKS.md.
        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<String> open = selections.findOpenSelectionIds();
        if (open.isEmpty()) {
            return;
        }
        String id = open.get(random.nextInt(open.size()));
        selections.findById(id).ifPresent(s -> {
            try {
                odds.changePrice(id, drift(s.getPrice(), random.nextDouble(-0.08, 0.08)));
            } catch (IllegalStateException | IllegalArgumentException e) {
                // A market can settle between the read and the update; skip this tick.
                log.debug("Simulator skipped {}: {}", id, e.getMessage());
            }
        });
    }

    /** Moves a price by {@code pct}, always by at least one tick, clamped to the legal range. */
    static BigDecimal drift(BigDecimal price, double pct) {
        BigDecimal moved = price.multiply(BigDecimal.valueOf(1 + pct)).setScale(2, RoundingMode.HALF_UP);
        if (moved.compareTo(price) == 0) {
            moved = price.add(pct >= 0 ? new BigDecimal("0.01") : new BigDecimal("-0.01"));
        }
        if (moved.compareTo(Selection.MIN_PRICE) < 0) {
            return Selection.MIN_PRICE.add(new BigDecimal("0.01"));
        }
        return moved.min(Selection.MAX_PRICE);
    }
}
