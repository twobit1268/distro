package dev.distro.bet;

import java.math.BigDecimal;
import java.util.UUID;

public record PlaceBetCommand(UUID betId, String userId, String selectionId, BigDecimal stake,
                              BigDecimal quotedPrice, PriceChangePolicy policy) {
}
