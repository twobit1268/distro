package dev.distro.wallet.web;

import dev.distro.wallet.Ledger;
import dev.distro.wallet.WalletService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class AccountController {

    private final WalletService wallet;
    private final Ledger ledger;

    public AccountController(WalletService wallet, Ledger ledger) {
        this.wallet = wallet;
        this.ledger = ledger;
    }

    /** Accounts open lazily: the first look at a new user creates it with the starting grant. */
    @GetMapping("/accounts/{userId}")
    public Ledger.AccountView account(@PathVariable String userId) {
        return wallet.getOrOpen(userId);
    }

    @GetMapping("/accounts/{userId}/ledger")
    public List<Ledger.EntryView> ledger(@PathVariable String userId, @RequestParam(defaultValue = "50") int limit) {
        return ledger.entries(userId, Math.min(limit, 200));
    }
}
