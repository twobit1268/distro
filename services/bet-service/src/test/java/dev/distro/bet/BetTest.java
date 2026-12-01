package dev.distro.bet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BetTest {

    private static final Instant NOW = Instant.parse("2026-11-30T18:00:00Z");

    static Bet bet(String stake, String price) {
        return new Bet(UUID.randomUUID(), "alice", "m-1", "s-home", new BigDecimal(stake),
                new BigDecimal(price), new BigDecimal(price), NOW);
    }

    @Test
    void happyPath_pendingAcceptedWon() {
        Bet bet = bet("10.00", "2.50");
        assertThat(bet.accept(NOW)).isTrue();
        assertThat(bet.settle("s-home", NOW)).isTrue();
        assertThat(bet.getStatus()).isEqualTo(BetStatus.WON);
        assertThat(bet.getPayout()).isEqualByComparingTo("25.00");
    }

    @Test
    void losingBetPaysZero() {
        Bet bet = bet("10.00", "2.50");
        bet.accept(NOW);
        bet.settle("s-away", NOW);
        assertThat(bet.getStatus()).isEqualTo(BetStatus.LOST);
        assertThat(bet.getPayout()).isEqualByComparingTo("0");
    }

    @Test
    void duplicateOrLateEventsAreNoOps() {
        Bet bet = bet("10.00", "2.50");
        bet.accept(NOW);
        assertThat(bet.accept(NOW)).as("second RESERVED").isFalse();
        assertThat(bet.reject("INSUFFICIENT_FUNDS", NOW)).as("REJECTED after ACCEPTED").isFalse();
        assertThat(bet.getStatus()).isEqualTo(BetStatus.ACCEPTED);

        bet.settle("s-home", NOW);
        assertThat(bet.settle("s-away", NOW)).as("second settlement").isFalse();
        assertThat(bet.getStatus()).isEqualTo(BetStatus.WON);
    }

    @Test
    void pendingBetCannotBeSettled_itMustBeAcceptedFirst() {
        Bet bet = bet("10.00", "2.50");
        assertThat(bet.settle("s-home", NOW)).isFalse();
        assertThat(bet.getStatus()).isEqualTo(BetStatus.PENDING);
    }

    @Test
    void rejectedBetIsFinal() {
        Bet bet = bet("10.00", "2.50");
        assertThat(bet.reject("INSUFFICIENT_FUNDS", NOW)).isTrue();
        assertThat(bet.accept(NOW)).isFalse();
        assertThat(bet.getStatus().isFinal()).isTrue();
        assertThat(bet.getRejectReason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @ParameterizedTest
    @CsvSource({"0.33, 3.33, 1.09", "1.00, 1.01, 1.01", "7.77, 2.13, 16.55", "1000.00, 1000.00, 1000000.00"})
    void payoutRoundsDownToTheCent(String stake, String price, String expected) {
        assertThat(bet(stake, price).potentialPayout()).isEqualByComparingTo(expected);
    }

    @Test
    void idempotencyComparesValuesNotScale() {
        Bet bet = bet("10.00", "2.50");
        assertThat(bet.sameRequestAs("alice", "s-home", new BigDecimal("10"), new BigDecimal("2.5"))).isTrue();
        assertThat(bet.sameRequestAs("alice", "s-home", new BigDecimal("11"), new BigDecimal("2.5"))).isFalse();
        assertThat(bet.sameRequestAs("bob", "s-home", new BigDecimal("10"), new BigDecimal("2.5"))).isFalse();
    }
}
