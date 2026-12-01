# Testing

Testing is the point of this project, so this document explains not just *how* to run each layer
but *what each one is for*: which kinds of bug it catches that the layers below it can't.

## The pyramid

```mermaid
flowchart TB
    L["<b>Load</b> · k6<br/>latency thresholds + money reconciliation under concurrency"]
    E["<b>End to end</b> · Playwright · 10<br/>real browser → nginx → gateway → services → Kafka → DBs → SSE"]
    I["<b>Integration</b> · Testcontainers · 23<br/>one service + real PostgreSQL + real Kafka"]
    C["<b>Contract</b> · JSON Schema<br/>producer output and consumer input checked against one shared schema"]
    U["<b>Unit</b> · JUnit 5 / Vitest<br/>pure rules: price policy, bet state machine, payout rounding, UI helpers"]
    L --- E --- I --- C --- U
```

| Layer | Where | Runs in | Speed | Needs |
|---|---|---|---|---|
| Unit | `services/*/src/test/**/*Test.java`, `frontend/src/**/*.test.ts` | `mvn test`, `npm test` | seconds | JDK 21 / Node 22 |
| Contract | `*ContractTest.java`, `OddsServiceClientTest`, `LiveEventHubTest`, `EventContractsTest` | `mvn test` | seconds | JDK 21 |
| Integration | `services/*/src/test/**/*IT.java` | `mvn verify` | ~1 min | Docker |
| End to end | `e2e/tests/*.spec.ts` | Playwright container | ~10 s on a running stack | Docker |
| Load | `load/place-bets.js` | k6 container | 20 s (smoke) / 80 s (load) | Docker |

## Running each layer

```bash
# Unit + contract (no Docker needed)
mvn test
cd frontend && npm ci && npm test && npm run typecheck

# Unit + contract + integration (Testcontainers starts PostgreSQL and Kafka)
mvn verify

# End to end: start the stack with prices frozen, then run Playwright in its official image
ODDS_SIMULATOR_ENABLED=false docker compose up -d --build --wait
docker compose --profile e2e run --rm --no-deps e2e

# Load: smoke (5 users, 20 s) or the default ramp to 50 users
docker compose --profile load run --rm --no-deps -e PROFILE=smoke k6
docker compose --profile load run --rm --no-deps k6

# API smoke test against any running stack
./scripts/smoke.sh http://localhost:3000
```

`--no-deps` matters on the `run` commands. Without it, Compose re-checks the stack and can recreate
services with different environment variables (this happened during development and turned the
odds simulator back on mid-run; see the [bug log](HOW_IT_WORKS.md#bugs-found-while-building-it)).

**Colima users:** Testcontainers needs to be told where the socket is:

```bash
export DOCKER_HOST=unix://$HOME/.colima/default/docker.sock
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

**Playwright on the host** (instead of the container) works too:
`cd e2e && npm ci && npx playwright install chromium && npx playwright test`.

## What each layer catches

### Unit tests

Fast, exhaustive checks of rules that have no I/O.

* `PriceChangePolicyTest`: the whole "odds moved" decision table (policy × direction × equal).
  It includes `2.0` vs `2.00` to make sure prices are compared with `compareTo`, not `equals`.
* `BetTest`: the state machine only moves forward; duplicate or late events are no-ops;
  payout rounds **down** to the cent (`0.33 × 3.33 = 1.0989 → 1.09`).
* `MarketTest`: a market settles once and only to one of its own selections; prices below 1.01
  are refused.
* `OddsSimulatorTest`: a 200-iteration property test that random drift never produces an
  illegal price.
* `JsonCodecTest`: money and timestamps round-trip exactly; unknown fields are tolerated (so
  producers can add fields); garbage is reported as non-retryable.
* `ProxyControllerTest`: the gateway forwards query parameters, the idempotency key and the
  trusted user header; it relays problem details unchanged and turns a dead upstream into a 502.
* Frontend `odds.test.ts` / `uuid.test.ts`: version-guarded price updates, the UI's copy of the
  price policy, payout rounding identical to the server's, and UUID generation without
  `crypto.randomUUID` (see Bug 4).

**Can't catch:** anything about SQL, Kafka, serialisation across services, or timing.

### Contract tests

Services agree on message shapes through **one JSON Schema per topic** in
`services/event-contracts`, plus a canonical example of each. Both sides are tested against the
same file:

* **Producer side**: each producing service drives its real code (with a capturing outbox, so no
  broker is needed) and validates the JSON it would publish. Examples: `OddsEventsContractTest`,
  `BetEventsContractTest.Produces`, `WalletEventsContractTest`.
* **Consumer side**: each consuming service decodes the canonical example into its own types and
  checks the fields it relies on. Examples: `BetEventsContractTest.Consumes`,
  `WalletEventsContractTest`, the gateway's `LiveEventHubTest` (every topic routes to the right
  SSE event).
* **HTTP contract**: `odds-api.selection` covers `GET /selections/{id}`. odds-service validates
  its real response in `OddsServiceIT`; bet-service maps the example in `OddsServiceClientTest`
  and checks that every failure mode becomes "unavailable" (fail closed), never a price.
* The schemas also guard themselves (`EventContractsTest`): every example must pass its own
  schema, a `REJECTED` reservation without a reason must fail, and money sent as a string must fail.

Why schemas and not Pact: one repository and one build, so a shared artifact gives the same
guarantee (change a schema and both sides' tests rerun in the same `mvn verify`) without a broker.
If the services moved to separate repositories, publishing these schemas to a registry, or moving
to Pact, would be the next step.

**Catches:** a renamed field, a number that became a string, a missing required field, an enum
value one side doesn't know. **Can't catch:** behaviour, ordering, or anything that needs the
broker.

### Integration tests (Testcontainers)

Each service runs as a full Spring Boot app against a real PostgreSQL 16 and a real Kafka 3.8
(`apache/kafka` KRaft image), wired with `@ServiceConnection`. Other services are simulated by
publishing their events; odds-service's price API is replaced with an in-memory fake in
bet-service's tests.

| Test class | Proves |
|---|---|
| `OddsServiceIT` | seed prices are relayed from the outbox and match the schema (the SQL migration builds those payloads by hand); a price change bumps the version and is published keyed by market; settlement freezes prices and happens once; the quote endpoint matches the HTTP contract |
| `OddsSimulatorStartupIT` | the app boots with the simulator **on** and publishes moves (regression for Bug 2) |
| `BetLifecycleIT` | full lifecycle with real events in and out; price moved against the bettor → 409 and nothing stored; moved in their favour → struck at the new price; odds-service down → 503 and nothing stored; a retry is answered even while odds-service is down; same key twice → one bet, one `bet.placed`; **8 concurrent requests with one key → exactly one 202**, and a new bet saved over an existing key fails on the primary key instead of overwriting it (Bug 10); duplicate reservation event → processed once; market settles while the stake reservation is in flight → graded when accepted |
| `WalletIdempotencyIT` | first look opens an account with one grant; the same `bet.placed` twice → one debit; the same bet re-emitted with a **new** eventId → still one debit (the ledger constraint, not just the inbox); `bet.settled` three times → one payout; insufficient funds → rejected, balance untouched; **20 concurrent bets of 100 on a 1,000 balance → exactly 10 accepted, balance 0** |

**Catches:** SQL and migration mistakes, transaction boundaries, lock behaviour, idempotency,
Kafka serialisation and keys, Spring wiring. **Can't catch:** problems between services, in the
container image, or in the browser.

### End-to-end tests (Playwright)

They drive the real UI in Chromium against the whole stack: nginx → gateway → services → Kafka →
three databases → SSE back to the browser. Every test uses a fresh user, and tests that settle
a market take one no other test touches, so the suite runs in parallel and can rerun against the
same stack.

| Spec | Scenario |
|---|---|
| `live-odds` | a price changed in odds-service appears in an open page without a reload, flashing ▲ (and ▼) |
| `place-bet` | bet goes PENDING → ACCEPTED and the balance drops; 600 + 600 on 1,000 → second bet REJECTED for insufficient funds; stake over the per-bet limit refused up front; same Idempotency-Key twice → one bet, charged once |
| `odds-change` | odds lengthen while the slip is open → banner shows `old → new`, bet struck at the better price and history shows "asked X"; odds shorten while the browser's stream is **cut** (a stale client) → server returns 409, dialog says nothing was charged, user accepts and places at the new price; policy "never" refuses even a better price |
| `settlement` | two bets on opposite sides, settle from the trader console → one WON, one LOST, balance and ledger agree |

**Catches:** everything that only shows up when the pieces meet. Five of the bugs in the bug log
were found here or by the manual end-to-end run, not by any lower layer. One more (Bug 10) only showed up on the CI runner.

### Load tests (k6)

`load/place-bets.js` ramps to 50 virtual users placing bets through the gateway, and retries 10%
of requests with the same idempotency key.

* **Thresholds (the gate):** error rate < 1%, p95 bet placement < 500 ms, p99 < 1 s, p95 markets
  < 300 ms, zero idempotency-replay mismatches.
* **Money reconciliation:** after the run, the script waits until no bet is PENDING, then checks
  for every user that `balance == 1000 − Σ stake(ACCEPTED bets)`. It **fails the run** if any
  wallet disagrees, or if it found no wallets to check at all (see Bug 6 for why that last check
  exists).

Result on a laptop (Apple Silicon, Colima VM with 6 CPUs and 8 GB, everything in one VM; an
illustration, not a capacity claim):

| | |
|---|---|
| Bets placed | 10,682 in 80 s (~130/s, ~280 HTTP req/s) |
| Bet placement latency | p95 14.7 ms, p99 < 25 ms |
| Errors | 0 |
| Wallets reconciled | 132 / 132 |

**Catches:** lost updates and double debits that only appear under concurrency, connection-pool
exhaustion, latency regressions. **Can't catch:** behaviour at real production scale. This is
one VM on a laptop.

## CI

[.github/workflows/ci.yml](../.github/workflows/ci.yml) runs the pyramid bottom up, with each job
as a gate:

```mermaid
flowchart LR
    B["backend<br/>mvn verify<br/>(unit, contract, Testcontainers)"] --> E["e2e<br/>compose up · smoke.sh ·<br/>Playwright · k6 smoke"]
    F["frontend<br/>typecheck · vitest · build"] --> E
    B --> K["k8s<br/>kind · kind-up.sh · smoke.sh"]
    F --> K
```

Test reports, the Playwright HTML report and traces, and service logs (on failure) are uploaded
as artifacts.

## Conventions

* Integration tests end in `IT` and run under Failsafe; everything else runs under Surefire.
* Tests assert through public boundaries (HTTP, Kafka, SQL row counts), not private state.
* No `Thread.sleep` for synchronisation: Awaitility and `TopicProbe.await` poll for a condition
  with a deadline. `TopicProbe.drain` exists for "exactly N, and no more" assertions.
* Every bug fix comes with a test that fails without it (see the bug log for which test).
