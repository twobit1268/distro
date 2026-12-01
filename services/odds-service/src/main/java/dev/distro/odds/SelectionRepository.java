package dev.distro.odds;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface SelectionRepository extends JpaRepository<Selection, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Selection s join fetch s.market where s.id = :id")
    Optional<Selection> findByIdForUpdate(String id);

    @Query("select s from Selection s join fetch s.market where s.id = :id")
    Optional<Selection> findWithMarket(String id);

    @Query("select s.id from Selection s where s.market.status = dev.distro.odds.MarketStatus.OPEN")
    List<String> findOpenSelectionIds();
}
