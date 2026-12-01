package dev.distro.bet.web;

import dev.distro.bet.Bet;
import dev.distro.bet.BetService;
import dev.distro.bet.PlaceBetCommand;
import dev.distro.bet.PlacementResult;
import dev.distro.bet.PriceChangePolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class BetController {

    private final BetService bets;

    public BetController(BetService bets) {
        this.bets = bets;
    }

    /**
     * Place a bet. The client generates the Idempotency-Key (a UUID) once per bet-slip submission
     * and resends the same key on retry, so a timeout followed by a retry cannot place two bets.
     */
    @PostMapping("/bets")
    public ResponseEntity<?> place(@RequestHeader("Idempotency-Key") UUID idempotencyKey,
                                   @RequestHeader("X-User-Id") String userId,
                                   @Valid @RequestBody PlaceBetRequest body) {
        PlaceBetCommand cmd = new PlaceBetCommand(idempotencyKey, userId, body.selectionId(), body.stake(),
                body.quotedPrice(), body.acceptPriceChange() == null ? PriceChangePolicy.NONE : body.acceptPriceChange());

        return switch (bets.place(cmd)) {
            case PlacementResult.Placed p -> ResponseEntity.status(HttpStatus.ACCEPTED).body(BetView.of(p.bet(), p.priceMoved()));
            case PlacementResult.Replayed r -> ResponseEntity.ok(BetView.of(r.bet(), false));
            case PlacementResult.PriceChanged pc -> {
                ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                        "Price changed from " + pc.quotedPrice() + " to " + pc.currentPrice());
                pd.setProperty("code", "PRICE_CHANGED");
                pd.setProperty("quotedPrice", pc.quotedPrice());
                pd.setProperty("currentPrice", pc.currentPrice());
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(pd);
            }
            case PlacementResult.Refused rf -> {
                // PRICE_UNAVAILABLE is our fault and worth retrying (503); the rest are about the request (422).
                HttpStatus status = "PRICE_UNAVAILABLE".equals(rf.code()) ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNPROCESSABLE_ENTITY;
                ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, rf.message());
                pd.setProperty("code", rf.code());
                yield ResponseEntity.status(status).body(pd);
            }
            case PlacementResult.KeyConflict kc -> {
                ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Idempotency-Key already used for a different bet");
                pd.setProperty("code", "IDEMPOTENCY_KEY_REUSED");
                yield ResponseEntity.unprocessableEntity().body(pd);
            }
        };
    }

    @GetMapping("/bets")
    public List<BetView> history(@RequestParam String userId, @RequestParam(defaultValue = "50") int limit) {
        return bets.history(userId, Math.min(limit, 200)).stream().map(b -> BetView.of(b, false)).toList();
    }

    @GetMapping("/bets/{id}")
    public ResponseEntity<BetView> one(@PathVariable UUID id) {
        return bets.find(id).map(b -> ResponseEntity.ok(BetView.of(b, false))).orElse(ResponseEntity.notFound().build());
    }

    public record PlaceBetRequest(
            @NotBlank String selectionId,
            @NotNull @DecimalMin("0.10") @DecimalMax("1000.00") @Digits(integer = 6, fraction = 2) BigDecimal stake,
            @NotNull @DecimalMin("1.01") BigDecimal quotedPrice,
            PriceChangePolicy acceptPriceChange) {
    }

    public record BetView(UUID id, String userId, String marketId, String selectionId, BigDecimal stake,
                          BigDecimal requestedPrice, BigDecimal price, String status, String rejectReason,
                          BigDecimal payout, BigDecimal potentialPayout, boolean priceMoved,
                          Instant createdAt, Instant updatedAt) {
        static BetView of(Bet b, boolean priceMoved) {
            return new BetView(b.getId(), b.getUserId(), b.getMarketId(), b.getSelectionId(), b.getStake(),
                    b.getRequestedPrice(), b.getPrice(), b.getStatus().name(), b.getRejectReason(), b.getPayout(),
                    b.potentialPayout(), priceMoved, b.getCreatedAt(), b.getUpdatedAt());
        }
    }
}
