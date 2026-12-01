package dev.distro.odds;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

class OddsSimulatorTest {

    @ParameterizedTest
    @CsvSource({"2.00, 0.05, 2.10", "2.00, -0.05, 1.90", "10.00, 0.001, 10.01"})
    void driftsByPercentage(String price, double pct, String expected) {
        assertThat(OddsSimulator.drift(new BigDecimal(price), pct)).isEqualByComparingTo(expected);
    }

    @Test
    void alwaysMovesAtLeastOneTick_soEveryTickProducesAVisibleChange() {
        assertThat(OddsSimulator.drift(new BigDecimal("1.50"), 0.001)).isEqualByComparingTo("1.51");
        assertThat(OddsSimulator.drift(new BigDecimal("1.50"), -0.001)).isEqualByComparingTo("1.49");
    }

    @RepeatedTest(200)
    void neverProducesAnIllegalPrice() {
        BigDecimal start = new BigDecimal(ThreadLocalRandom.current().nextDouble(1.01, 1.10)).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal next = OddsSimulator.drift(start, ThreadLocalRandom.current().nextDouble(-0.08, 0.08));
        assertThat(next).isGreaterThanOrEqualTo(Selection.MIN_PRICE).isLessThanOrEqualTo(Selection.MAX_PRICE);
    }
}
