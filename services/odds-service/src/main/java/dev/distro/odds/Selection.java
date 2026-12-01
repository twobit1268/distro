package dev.distro.odds;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity
@Table(name = "selection")
public class Selection {

    /** Decimal odds below 1.01 would mean the bettor gets back less than their stake on a win. */
    public static final BigDecimal MIN_PRICE = new BigDecimal("1.01");
    public static final BigDecimal MAX_PRICE = new BigDecimal("1000.00");

    @Id
    private String id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "market_id")
    private Market market;
    private String name;
    private BigDecimal price;
    /**
     * Not a JPA @Version: it is the public price version carried on odds.changed, so it must only
     * move when the price moves, and it is bumped under a row lock in {@link OddsService}.
     */
    private long version;
    private int displayOrder;

    protected Selection() {
    }

    /** @return the previous price. */
    public BigDecimal reprice(BigDecimal newPrice) {
        BigDecimal normalised = newPrice.setScale(2, RoundingMode.HALF_UP);
        if (normalised.compareTo(MIN_PRICE) < 0 || normalised.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("Price " + normalised + " outside " + MIN_PRICE + ".." + MAX_PRICE);
        }
        BigDecimal previous = price;
        price = normalised;
        version++;
        return previous;
    }

    public String getId() { return id; }
    public Market getMarket() { return market; }
    public String getName() { return name; }
    public BigDecimal getPrice() { return price; }
    public long getVersion() { return version; }
    public int getDisplayOrder() { return displayOrder; }
}
