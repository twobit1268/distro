package dev.distro.wallet;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Plain SQL on purpose: for money, every lock and every constraint should be visible in the code
 * rather than implied by an ORM.
 */
@Repository
public class Ledger {

    private final JdbcTemplate jdbc;

    public Ledger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this call created the account (exactly one caller ever sees true). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean openIfAbsent(String userId) {
        return jdbc.update("INSERT INTO account (user_id, balance) VALUES (?, 0) ON CONFLICT DO NOTHING", userId) == 1;
    }

    /**
     * Locks the account row for the rest of the transaction. Two events for the same user
     * (say, two bets on different Kafka partitions) are then applied one after the other
     * instead of both reading the same balance and one update overwriting the other.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal lockBalance(String userId) {
        return jdbc.queryForObject("SELECT balance FROM account WHERE user_id = ? FOR UPDATE", BigDecimal.class, userId);
    }

    /**
     * Appends an entry and moves the balance. The unique (reference_id, entry_type) constraint is
     * the last line of defence against double-crediting: even if the inbox check were bypassed,
     * the second insert does nothing and the balance is left alone.
     *
     * @return the new balance, or empty if this entry already existed
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BigDecimal> post(String userId, EntryType type, BigDecimal amount, String reference) {
        int inserted = jdbc.update("""
                INSERT INTO ledger_entry (user_id, entry_type, amount, reference_id, balance_after)
                SELECT ?, ?, ?, ?, balance + ? FROM account WHERE user_id = ?
                ON CONFLICT (reference_id, entry_type) DO NOTHING
                """, userId, type.name(), amount, reference, amount, userId);
        if (inserted == 0) {
            return Optional.empty();
        }
        return Optional.of(jdbc.queryForObject(
                "UPDATE account SET balance = balance + ?, updated_at = now() WHERE user_id = ? RETURNING balance",
                BigDecimal.class, amount, userId));
    }

    public boolean hasEntry(String reference, EntryType type) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM ledger_entry WHERE reference_id = ? AND entry_type = ?",
                Integer.class, reference, type.name());
        return n != null && n > 0;
    }

    public Optional<AccountView> account(String userId) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT user_id, balance, updated_at FROM account WHERE user_id = ?",
                    (rs, i) -> new AccountView(rs.getString(1), rs.getBigDecimal(2), rs.getTimestamp(3).toInstant()),
                    userId));
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    public List<EntryView> entries(String userId, int limit) {
        return jdbc.query("""
                SELECT id, entry_type, amount, reference_id, balance_after, created_at
                  FROM ledger_entry WHERE user_id = ? ORDER BY id DESC LIMIT ?
                """, (rs, i) -> new EntryView(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4),
                rs.getBigDecimal(5), rs.getTimestamp(6).toInstant()), userId, limit);
    }

    public record AccountView(String userId, BigDecimal balance, Instant updatedAt) {
    }

    public record EntryView(long id, String type, BigDecimal amount, String reference, BigDecimal balanceAfter,
                            Instant createdAt) {
    }
}
