package dev.distro.bet;

import dev.distro.common.events.BetSettled;
import dev.distro.common.events.BetStatusChanged;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.OutboxWriter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** Grades bets and emits the events the wallet needs to pay out. */
@Component
public class Settlement {

    private final OutboxWriter outbox;
    private final Clock clock;

    public Settlement(OutboxWriter outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void grade(Bet bet, String winningSelectionId) {
        Instant now = Instant.now(clock);
        if (!bet.settle(winningSelectionId, now)) {
            return;
        }
        BetSettled.Result result = bet.getStatus() == BetStatus.WON ? BetSettled.Result.WON : BetSettled.Result.LOST;
        outbox.append(Topics.BET_SETTLED, bet.getId().toString(), new BetSettled(UUID.randomUUID(), now,
                bet.getId(), bet.getUserId(), bet.getMarketId(), result, bet.getStake(), bet.getPayout()));
        outbox.append(Topics.BET_STATUS, bet.getId().toString(), new BetStatusChanged(UUID.randomUUID(), now,
                bet.getId(), bet.getUserId(), bet.getStatus().name(), bet.getPrice(), bet.getPayout(), null));
    }
}
