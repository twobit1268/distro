package dev.distro.bet;

/**
 * Bet lifecycle.
 * <pre>
 *   PENDING ──(stake reserved)──▶ ACCEPTED ──(market settled)──▶ WON | LOST
 *      └──────(funds rejected)──▶ REJECTED
 * </pre>
 * Transitions only move forward. A duplicate or late event that would move a bet backwards is
 * ignored, which is what makes the handlers safe to replay.
 */
public enum BetStatus {
    PENDING, ACCEPTED, REJECTED, WON, LOST;

    public boolean isFinal() {
        return this == REJECTED || this == WON || this == LOST;
    }
}
