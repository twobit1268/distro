package dev.distro.common.events;

import java.util.List;

/**
 * Every Kafka topic in the platform, in one place.
 *
 * <p>Message keys are chosen for ordering: anything about one market is keyed by marketId,
 * anything about one bet by betId, and balance updates by userId. Kafka only orders messages
 * within a partition, so the key decides what is guaranteed to arrive in order.
 */
public final class Topics {

    /** Price of one selection changed. Key: marketId. Producer: odds-service. */
    public static final String ODDS_CHANGED = "odds.changed";
    /** A market has a result. Key: marketId. Producer: odds-service. */
    public static final String MARKET_SETTLED = "market.settled";
    /** A bet passed price validation and needs its stake reserved. Key: betId. Producer: bet-service. */
    public static final String BET_PLACED = "bet.placed";
    /** Outcome of a stake reservation. Key: betId. Producer: wallet-service. */
    public static final String WALLET_RESERVATION = "wallet.reservation";
    /** A bet was graded against a market result. Key: betId. Producer: bet-service. */
    public static final String BET_SETTLED = "bet.settled";
    /** UI-facing bet lifecycle updates. Key: betId. Producer: bet-service. */
    public static final String BET_STATUS = "bet.status";
    /** UI-facing balance updates. Key: userId. Producer: wallet-service. */
    public static final String BALANCE_CHANGED = "wallet.balance-changed";

    public static final List<String> ALL = List.of(
            ODDS_CHANGED, MARKET_SETTLED, BET_PLACED, WALLET_RESERVATION,
            BET_SETTLED, BET_STATUS, BALANCE_CHANGED);

    /** Suffix used by Spring Kafka's DeadLetterPublishingRecoverer. */
    public static final String DLT_SUFFIX = ".DLT";

    private Topics() {
    }
}
