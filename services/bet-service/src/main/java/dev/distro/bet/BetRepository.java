package dev.distro.bet;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BetRepository extends JpaRepository<Bet, UUID> {

    List<Bet> findByUserIdOrderByCreatedAtDesc(String userId, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bet b where b.id = :id")
    Optional<Bet> findByIdForUpdate(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bet b where b.marketId = :marketId and b.status = :status order by b.id")
    List<Bet> findByMarketAndStatusForUpdate(String marketId, BetStatus status);
}
