package dev.distro.odds;

import dev.distro.common.events.MarketSettled;
import dev.distro.common.events.OddsChanged;
import dev.distro.common.events.Topics;
import dev.distro.common.messaging.OutboxWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OddsService {

    private final MarketRepository markets;
    private final SelectionRepository selections;
    private final OutboxWriter outbox;
    private final Clock clock;

    public OddsService(MarketRepository markets, SelectionRepository selections, OutboxWriter outbox, Clock clock) {
        this.markets = markets;
        this.selections = selections;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Market> allMarkets() {
        return markets.findAllWithSelections();
    }

    @Transactional(readOnly = true)
    public Selection selection(String selectionId) {
        Selection s = selections.findWithMarket(selectionId)
                .orElseThrow(() -> new NotFoundException("Unknown selection " + selectionId));
        return s;
    }

    /**
     * Changes a price and records the event in the same transaction. The row lock serialises the
     * simulator and the admin endpoint, so versions never collide or skip.
     */
    @Transactional
    public OddsChanged changePrice(String selectionId, BigDecimal newPrice) {
        Selection selection = selections.findByIdForUpdate(selectionId)
                .orElseThrow(() -> new NotFoundException("Unknown selection " + selectionId));
        if (selection.getMarket().getStatus() != MarketStatus.OPEN) {
            throw new IllegalStateException("Market " + selection.getMarket().getId() + " is settled; prices are frozen");
        }
        BigDecimal previous = selection.reprice(newPrice);
        OddsChanged event = new OddsChanged(UUID.randomUUID(), Instant.now(clock),
                selection.getMarket().getId(), selection.getId(), previous, selection.getPrice(), selection.getVersion());
        outbox.append(Topics.ODDS_CHANGED, event.marketId(), event);
        return event;
    }

    @Transactional
    public MarketSettled settle(String marketId, String winningSelectionId) {
        Market market = markets.findByIdForUpdate(marketId)
                .orElseThrow(() -> new NotFoundException("Unknown market " + marketId));
        market.settle(winningSelectionId);
        MarketSettled event = new MarketSettled(UUID.randomUUID(), Instant.now(clock), marketId, winningSelectionId);
        outbox.append(Topics.MARKET_SETTLED, marketId, event);
        return event;
    }
}
