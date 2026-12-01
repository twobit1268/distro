package dev.distro.bet;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole odds-moved decision table, one row per case. */
class PriceChangePolicyTest {

    @ParameterizedTest(name = "{0}: quoted {1}, now {2} -> accepted={3} at {4}")
    @CsvSource({
            // policy, quoted, current, accepted, struck price, moved
            "NONE,   2.00, 2.00, true,  2.00, false",
            "NONE,   2.00, 2.10, false, 2.10, true",
            "NONE,   2.00, 1.90, false, 1.90, true",
            "HIGHER, 2.00, 2.10, true,  2.10, true",
            "HIGHER, 2.00, 1.90, false, 1.90, true",
            "HIGHER, 2.00, 2.00, true,  2.00, false",
            "ANY,    2.00, 1.50, true,  1.50, true",
            "ANY,    2.00, 3.00, true,  3.00, true",
            // 2.0 and 2.00 are the same price; compareTo, not equals.
            "NONE,   2.0,  2.00, true,  2.00, false",
    })
    void decides(PriceChangePolicy policy, BigDecimal quoted, BigDecimal current,
                 boolean accepted, BigDecimal struck, boolean moved) {
        PriceChangePolicy.Decision d = policy.decide(quoted, current);
        assertThat(d.accepted()).isEqualTo(accepted);
        assertThat(d.price()).isEqualByComparingTo(struck);
        assertThat(d.priceMoved()).isEqualTo(moved);
    }
}
