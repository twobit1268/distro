package dev.distro.bet.messaging;

import dev.distro.bet.Bet;
import dev.distro.bet.BetRepository;
import dev.distro.bet.BetStatus;
import dev.distro.bet.MarketStateProjection;
import dev.distro.bet.Settlement;
import dev.distro.common.events.MarketSettled;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.Inbox;
import dev.distro.common.messaging.JsonCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
public class MarketSettledListener {

    private static final Logger log = LoggerFactory.getLogger(MarketSettledListener.class);
    static final String CONSUMER = "bet-service.market-settled";

    private final MarketStateProjection markets;
    private final BetRepository bets;
    private final Settlement settlement;
    private final Inbox inbox;

    public MarketSettledListener(MarketStateProjection markets, BetRepository bets, Settlement settlement, Inbox inbox) {
        this.markets = markets;
        this.bets = bets;
        this.settlement = settlement;
        this.inbox = inbox;
    }

    /**
     * Only ACCEPTED bets are graded here. A bet still PENDING (its stake reservation in flight) is
     * graded when the reservation answer arrives; see {@link ReservationListener}. Grading it now
     * would let bet.settled overtake the stake debit in the wallet.
     */
    @KafkaListener(topics = Topics.MARKET_SETTLED, groupId = "bet-service")
    @Transactional
    public void onMarketSettled(String payload) {
        MarketSettled e = JsonCodec.decode(payload, MarketSettled.class);
        if (!inbox.firstDelivery(e.eventId(), CONSUMER)) {
            return;
        }
        markets.markSettled(e.marketId(), e.winningSelectionId());
        List<Bet> open = bets.findByMarketAndStatusForUpdate(e.marketId(), BetStatus.ACCEPTED);
        open.forEach(bet -> settlement.grade(bet, e.winningSelectionId()));
        log.info("Market {} settled, winner {}, graded {} bets", e.marketId(), e.winningSelectionId(), open.size());
    }
}
