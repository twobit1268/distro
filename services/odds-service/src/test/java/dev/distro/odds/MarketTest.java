package dev.distro.odds;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketTest {

    @Test
    void settlesOnce() {
        Market m = OddsEventsContractTest.market("m-1", "s-1", "s-2");
        m.settle("s-1");
        assertThat(m.getStatus()).isEqualTo(MarketStatus.SETTLED);
        assertThatThrownBy(() -> m.settle("s-2")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesAWinnerFromAnotherMarket() {
        Market m = OddsEventsContractTest.market("m-1", "s-1", "s-2");
        assertThatThrownBy(() -> m.settle("s-99")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void repricingBumpsVersionAndRejectsSubMinimumOdds() {
        Selection s = OddsEventsContractTest.market("m-1", "s-1").getSelections().get(0);
        BigDecimal previous = s.reprice(new BigDecimal("2.456"));
        assertThat(previous).isEqualByComparingTo("2.00");
        assertThat(s.getPrice()).isEqualByComparingTo("2.46");
        assertThat(s.getVersion()).isEqualTo(2);
        assertThatThrownBy(() -> s.reprice(new BigDecimal("1.00"))).isInstanceOf(IllegalArgumentException.class);
    }
}
