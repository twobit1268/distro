package dev.distro.wallet;

public enum EntryType {
    /** Fake starting credit when an account is first seen. */
    INITIAL_GRANT,
    /** Stake taken when a bet is placed (negative amount). */
    STAKE,
    /** Winnings credited when a bet settles as WON (positive amount, includes the stake back). */
    PAYOUT
}
