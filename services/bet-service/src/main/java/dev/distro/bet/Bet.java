package dev.distro.bet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bet")
public class Bet {

    /** The client's idempotency key. Using it as the primary key makes duplicate submits impossible. */
    @Id
    private UUID id;
    private String userId;
    private String marketId;
    private String selectionId;
    private BigDecimal stake;
    /** The price the user saw. Kept for audit and to answer "why is my price different?". */
    private BigDecimal requestedPrice;
    /** The price the bet is struck at. */
    private BigDecimal price;
    @Enumerated(EnumType.STRING)
    private BetStatus status;
    private String rejectReason;
    private BigDecimal payout;
    @Column(updatable = false)
    private Instant createdAt;
    private Instant updatedAt;

    protected Bet() {
    }

    public Bet(UUID id, String userId, String marketId, String selectionId, BigDecimal stake,
               BigDecimal requestedPrice, BigDecimal price, Instant now) {
        this.id = id;
        this.userId = userId;
        this.marketId = marketId;
        this.selectionId = selectionId;
        this.stake = stake;
        this.requestedPrice = requestedPrice;
        this.price = price;
        this.status = BetStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** @return false if the bet was not PENDING (a duplicate or late event), in which case nothing changes. */
    public boolean accept(Instant now) {
        return transition(BetStatus.PENDING, BetStatus.ACCEPTED, now);
    }

    public boolean reject(String reason, Instant now) {
        if (transition(BetStatus.PENDING, BetStatus.REJECTED, now)) {
            this.rejectReason = reason;
            return true;
        }
        return false;
    }

    /** Grades an ACCEPTED bet against the winning selection. */
    public boolean settle(String winningSelectionId, Instant now) {
        boolean won = selectionId.equals(winningSelectionId);
        if (transition(BetStatus.ACCEPTED, won ? BetStatus.WON : BetStatus.LOST, now)) {
            this.payout = won ? potentialPayout() : BigDecimal.ZERO.setScale(2);
            return true;
        }
        return false;
    }

    /**
     * Stake times decimal odds, rounded down to the cent. Rounding down is deliberate: rounding
     * half-up would, over millions of bets, pay out fractions of a cent that were never won.
     */
    public BigDecimal potentialPayout() {
        return stake.multiply(price).setScale(2, RoundingMode.DOWN);
    }

    public boolean sameRequestAs(String userId, String selectionId, BigDecimal stake, BigDecimal requestedPrice) {
        return this.userId.equals(userId)
                && this.selectionId.equals(selectionId)
                && this.stake.compareTo(stake) == 0
                && this.requestedPrice.compareTo(requestedPrice) == 0;
    }

    private boolean transition(BetStatus from, BetStatus to, Instant now) {
        if (status != from) {
            return false;
        }
        status = to;
        updatedAt = now;
        return true;
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public String getMarketId() { return marketId; }
    public String getSelectionId() { return selectionId; }
    public BigDecimal getStake() { return stake; }
    public BigDecimal getRequestedPrice() { return requestedPrice; }
    public BigDecimal getPrice() { return price; }
    public BetStatus getStatus() { return status; }
    public String getRejectReason() { return rejectReason; }
    public BigDecimal getPayout() { return payout; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
