package dev.distro.wallet.messaging;

import dev.distro.common.events.BetPlaced;
import dev.distro.common.events.BetSettled;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.Inbox;
import dev.distro.common.messaging.JsonCodec;
import dev.distro.wallet.WalletService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each handler runs in one database transaction: inbox row + ledger entry + balance + outbox
 * events commit together. The Kafka offset is committed after that. A crash in between replays
 * the record, the inbox row is already there, and nothing happens twice.
 */
@Component
public class BetEventsListener {

    static final String PLACED_CONSUMER = "wallet-service.bet-placed";
    static final String SETTLED_CONSUMER = "wallet-service.bet-settled";

    private final WalletService wallet;
    private final Inbox inbox;

    public BetEventsListener(WalletService wallet, Inbox inbox) {
        this.wallet = wallet;
        this.inbox = inbox;
    }

    @KafkaListener(topics = Topics.BET_PLACED, groupId = "wallet-service")
    @Transactional
    public void onBetPlaced(String payload) {
        BetPlaced e = JsonCodec.decode(payload, BetPlaced.class);
        if (inbox.firstDelivery(e.eventId(), PLACED_CONSUMER)) {
            wallet.reserveStake(e);
        }
    }

    @KafkaListener(topics = Topics.BET_SETTLED, groupId = "wallet-service")
    @Transactional
    public void onBetSettled(String payload) {
        BetSettled e = JsonCodec.decode(payload, BetSettled.class);
        if (inbox.firstDelivery(e.eventId(), SETTLED_CONSUMER)) {
            wallet.applySettlement(e);
        }
    }
}
