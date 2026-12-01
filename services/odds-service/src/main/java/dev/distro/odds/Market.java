package dev.distro.odds;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "market")
public class Market {

    @Id
    private String id;
    private String name;
    private String sport;
    private Instant startsAt;
    @Enumerated(EnumType.STRING)
    private MarketStatus status;
    private String winningSelectionId;

    @OneToMany(mappedBy = "market", cascade = CascadeType.ALL)
    @OrderBy("displayOrder")
    private List<Selection> selections = new ArrayList<>();

    protected Market() {
    }

    public void settle(String winningSelectionId) {
        if (status == MarketStatus.SETTLED) {
            throw new IllegalStateException("Market " + id + " is already settled");
        }
        boolean known = selections.stream().anyMatch(s -> s.getId().equals(winningSelectionId));
        if (!known) {
            throw new IllegalArgumentException("Selection " + winningSelectionId + " is not in market " + id);
        }
        this.status = MarketStatus.SETTLED;
        this.winningSelectionId = winningSelectionId;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getSport() { return sport; }
    public Instant getStartsAt() { return startsAt; }
    public MarketStatus getStatus() { return status; }
    public String getWinningSelectionId() { return winningSelectionId; }
    public List<Selection> getSelections() { return selections; }
}
