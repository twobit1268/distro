package dev.distro.odds;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface MarketRepository extends JpaRepository<Market, String> {

    @EntityGraph(attributePaths = "selections")
    @Query("select m from Market m order by m.startsAt, m.id")
    List<Market> findAllWithSelections();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Market m where m.id = :id")
    Optional<Market> findByIdForUpdate(String id);
}
