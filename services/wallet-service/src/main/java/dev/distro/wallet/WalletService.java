package dev.distro.wallet;

import dev.distro.common.events.BalanceChanged;
import dev.distro.common.events.BetPlaced;
import dev.distro.common.events.BetSettled;
import dev.distro.common.events.FundsReservation;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class WalletService {

    private static final Logger log = LoggerFactory.getLogger(WalletService.class);

    private final Ledger ledger;
    private final OutboxWriter outbox;
    private final Clock clock;
    private final BigDecimal initialGrant;

    public WalletService(Ledger ledger, OutboxWriter outbox, Clock clock,
                         @Value("${wallet.initial-grant:1000.00}") BigDecimal initialGrant) {
        this.ledger = ledger;
        this.outbox = outbox;
        this.clock = clock;
        this.initialGrant = initialGrant;
    }

    /**
     * Opens the account on first sight with a fake starting balance. Safe under concurrency:
     * INSERT ... ON CONFLICT means only one caller creates the account and grants the credit,
     * however many requests for a new user arrive at once.
     */
    @Transactional
    public Ledger.AccountView getOrOpen(String userId) {
        ensureOpen(userId);
        return ledger.account(userId).orElseThrow();
    }

    /** Stake reservation for a newly placed bet. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void reserveStake(BetPlaced bet) {
        ensureOpen(bet.userId());
        BigDecimal balance = ledger.lockBalance(bet.userId());
        Instant now = Instant.now(clock);
        String ref = bet.betId().toString();

        if (balance.compareTo(bet.stake()) < 0) {
            outbox.append(Topics.WALLET_RESERVATION, ref, new FundsReservation(UUID.randomUUID(), now, bet.betId(),
                    bet.userId(), FundsReservation.Outcome.REJECTED, "INSUFFICIENT_FUNDS", balance));
            return;
        }
        Optional<BigDecimal> after = ledger.post(bet.userId(), EntryType.STAKE, bet.stake().negate(), ref);
        // Empty means the stake for this bet was already taken (a replay that slipped past the
        // inbox). Re-announce RESERVED so the bet still completes, without debiting twice.
        BigDecimal newBalance = after.orElse(balance);
        outbox.append(Topics.WALLET_RESERVATION, ref, new FundsReservation(UUID.randomUUID(), now, bet.betId(),
                bet.userId(), FundsReservation.Outcome.RESERVED, null, newBalance));
        after.ifPresent(b -> balanceChanged(bet.userId(), b, bet.stake().negate(), EntryType.STAKE, ref, now));
    }

    /** Pays out a winning bet. Losing bets need no money movement: the stake was taken at placement. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void applySettlement(BetSettled settled) {
        if (settled.result() != BetSettled.Result.WON || settled.payout().signum() == 0) {
            return;
        }
        String ref = settled.betId().toString();
        if (!ledger.hasEntry(ref, EntryType.STAKE)) {
            // Paying out a bet we never took a stake for would create money. bet-service only
            // settles ACCEPTED bets, so this means events arrived in an impossible order: retry,
            // then dead-letter for investigation rather than guess.
            throw new IllegalStateException("Payout for bet " + ref + " with no stake on the ledger");
        }
        ledger.lockBalance(settled.userId());
        Instant now = Instant.now(clock);
        ledger.post(settled.userId(), EntryType.PAYOUT, settled.payout(), ref)
                .ifPresentOrElse(
                        b -> balanceChanged(settled.userId(), b, settled.payout(), EntryType.PAYOUT, ref, now),
                        () -> log.info("Payout for bet {} already applied", ref));
    }

    private void ensureOpen(String userId) {
        if (ledger.openIfAbsent(userId)) {
            Instant now = Instant.now(clock);
            ledger.post(userId, EntryType.INITIAL_GRANT, initialGrant, "grant:" + userId)
                    .ifPresent(b -> balanceChanged(userId, b, initialGrant, EntryType.INITIAL_GRANT, "grant:" + userId, now));
        }
    }

    private void balanceChanged(String userId, BigDecimal balance, BigDecimal delta, EntryType type, String ref, Instant now) {
        outbox.append(Topics.BALANCE_CHANGED, userId,
                new BalanceChanged(UUID.randomUUID(), now, userId, balance, delta, type.name(), ref));
    }
}
