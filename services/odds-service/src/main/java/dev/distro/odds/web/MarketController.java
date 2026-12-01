package dev.distro.odds.web;

import dev.distro.common.events.MarketSettled;
import dev.distro.common.events.OddsChanged;
import dev.distro.odds.Market;
import dev.distro.odds.OddsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@RestController
public class MarketController {

    private final OddsService odds;

    public MarketController(OddsService odds) {
        this.odds = odds;
    }

    @GetMapping("/markets")
    public List<MarketView> markets() {
        return odds.allMarkets().stream().map(MarketView::of).toList();
    }

    /**
     * The authoritative current price of one selection. bet-service calls this at placement time
     * so a bet is never struck at a price odds-service has already moved away from.
     */
    @GetMapping("/selections/{selectionId}")
    public SelectionQuote quote(@PathVariable String selectionId) {
        return SelectionQuote.of(odds.selection(selectionId));
    }

    /** Admin/test hook: set a price explicitly. E2E tests use it to force an odds change mid-quote. */
    @PutMapping("/selections/{selectionId}/price")
    public OddsChanged setPrice(@PathVariable String selectionId, @Valid @RequestBody PriceRequest body) {
        return odds.changePrice(selectionId, body.price());
    }

    /** Admin hook: record a result. In a real system this comes from a results feed. */
    @PostMapping("/markets/{marketId}/settle")
    public MarketSettled settle(@PathVariable String marketId, @Valid @RequestBody SettleRequest body) {
        return odds.settle(marketId, body.winningSelectionId());
    }

    public record PriceRequest(@NotNull @DecimalMin("1.01") BigDecimal price) {
    }

    public record SettleRequest(@NotBlank String winningSelectionId) {
    }

    public record SelectionQuote(String selectionId, String marketId, BigDecimal price, long version, String marketStatus) {
        static SelectionQuote of(dev.distro.odds.Selection s) {
            return new SelectionQuote(s.getId(), s.getMarket().getId(), s.getPrice(), s.getVersion(),
                    s.getMarket().getStatus().name());
        }
    }

    public record SelectionView(String id, String name, BigDecimal price, long version) {
    }

    public record MarketView(String id, String name, String sport, Instant startsAt, String status,
                             String winningSelectionId, List<SelectionView> selections) {
        static MarketView of(Market m) {
            return new MarketView(m.getId(), m.getName(), m.getSport(), m.getStartsAt(), m.getStatus().name(),
                    m.getWinningSelectionId(),
                    m.getSelections().stream()
                            .map(s -> new SelectionView(s.getId(), s.getName(), s.getPrice(), s.getVersion()))
                            .toList());
        }
    }
}
