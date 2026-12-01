package dev.distro.wallet;

import dev.distro.common.events.BetPlaced;
import dev.distro.common.events.BetSettled;
import dev.distro.common.events.DomainEvent;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.common.messaging.OutboxWriter;
import dev.distro.contracts.EventContracts;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Producer and consumer contract checks for wallet-service, plus its money rules in isolation. */
class WalletEventsContractTest {

    record Published(String topic, String json) {
    }

    final List<Published> published = new ArrayList<>();
    final OutboxWriter outbox = new OutboxWriter(null) {
        @Override
        public void append(String topic, String key, DomainEvent event) {
            published.add(new Published(topic, JsonCodec.encode(event)));
        }
    };
    final Ledger ledger = mock(Ledger.class);
    final WalletService wallet = new WalletService(ledger, outbox,
            Clock.fixed(Instant.parse("2026-11-30T18:00:00Z"), ZoneOffset.UTC), new BigDecimal("1000.00"));

    @Test
    void consumesBetPlacedExample_andProducesReservedAndBalanceChanged() {
        BetPlaced placed = JsonCodec.decode(EventContracts.example(Topics.BET_PLACED), BetPlaced.class);
        when(ledger.lockBalance(placed.userId())).thenReturn(new BigDecimal("100.00"));
        when(ledger.post(eq(placed.userId()), eq(EntryType.STAKE), any(), anyString())).thenReturn(Optional.of(new BigDecimal("90.00")));

        wallet.reserveStake(placed);

        assertThat(published).extracting(Published::topic).containsExactly(Topics.WALLET_RESERVATION, Topics.BALANCE_CHANGED);
        published.forEach(p -> EventContracts.assertHonours(p.topic(), p.json()));
        assertThat(published.get(0).json()).contains("\"outcome\":\"RESERVED\"");
    }

    @Test
    void producesRejectedWithReason_whenFundsAreShort() {
        BetPlaced placed = JsonCodec.decode(EventContracts.example(Topics.BET_PLACED), BetPlaced.class);
        when(ledger.lockBalance(placed.userId())).thenReturn(new BigDecimal("3.00"));

        wallet.reserveStake(placed);

        assertThat(published).hasSize(1);
        EventContracts.assertHonours(Topics.WALLET_RESERVATION, published.get(0).json());
        assertThat(published.get(0).json()).contains("INSUFFICIENT_FUNDS");
        verify(ledger, never()).post(anyString(), eq(EntryType.STAKE), any(), anyString());
    }

    @Test
    void consumesBetSettledExample_andCreditsPayout() {
        BetSettled settled = JsonCodec.decode(EventContracts.example(Topics.BET_SETTLED), BetSettled.class);
        when(ledger.hasEntry(settled.betId().toString(), EntryType.STAKE)).thenReturn(true);
        when(ledger.post(settled.userId(), EntryType.PAYOUT, settled.payout(), settled.betId().toString()))
                .thenReturn(Optional.of(new BigDecimal("1012.50")));

        wallet.applySettlement(settled);

        assertThat(published).extracting(Published::topic).containsExactly(Topics.BALANCE_CHANGED);
        EventContracts.assertHonours(Topics.BALANCE_CHANGED, published.get(0).json());
    }

    @Test
    void refusesToPayOutABetWhoseStakeWasNeverTaken() {
        BetSettled settled = JsonCodec.decode(EventContracts.example(Topics.BET_SETTLED), BetSettled.class);
        when(ledger.hasEntry(anyString(), eq(EntryType.STAKE))).thenReturn(false);
        assertThatThrownBy(() -> wallet.applySettlement(settled)).isInstanceOf(IllegalStateException.class);
        assertThat(published).isEmpty();
    }

    @Test
    void losingBetMovesNoMoney() {
        BetSettled lost = new BetSettled(UUID.randomUUID(), Instant.now(), UUID.randomUUID(), "alice", "m-1",
                BetSettled.Result.LOST, new BigDecimal("10.00"), BigDecimal.ZERO);
        wallet.applySettlement(lost);
        assertThat(published).isEmpty();
        verify(ledger, never()).post(anyString(), any(), any(), anyString());
    }
}
