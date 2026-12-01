# How it works: design decisions and the bug log

This document covers the decisions that matter in a system that moves (play) money between
services, the trade-offs behind them, and the real bugs found while building it.

## 1. Every event goes through a transactional outbox

**Problem.** "Update the database, then publish to Kafka" has two failure windows. Crash after the
commit and before the publish, and the event is lost (the wallet never hears about the bet).
Publish first and then fail to commit, and the event describes something that never happened.

**Decision.** Services never call Kafka from business code. `OutboxWriter.append()` inserts the
event into the service's own `outbox_event` table **in the same transaction** as the state change.
It is declared `Propagation.MANDATORY`, so calling it outside a transaction is an error rather
than a silent bug. `OutboxRelay` polls unpublished rows every 200 ms, sends them, **waits for the
broker's acknowledgement**, and only then marks them published.

**Consequences.**

* Delivery is **at-least-once**. If the relay crashes between the send and the `UPDATE`, those rows
  go out again. Every consumer therefore has to be idempotent (next section).
* Several replicas can run the relay: `SELECT … FOR UPDATE SKIP LOCKED` hands each one different
  rows.
* Seed data uses the same pipe: the odds-service migration that creates the fixtures also inserts
  one `odds.changed` outbox row per selection.
* Ordering: rows are relayed in `id` order and Kafka keeps per-key order, but with two relaying
  replicas two events for the same key *could* in theory be published out of order. Consumers
  don't rely on it: prices carry a `version`, and the bet state machine only moves forward.
* Polling adds up to ~200 ms of latency. Change-data-capture (Debezium reading the WAL) would
  remove the polling, at the cost of running Kafka Connect. For this system, polling is the
  simpler choice.

## 2. Idempotency, at three levels

Kafka redelivers, the relay resends, and clients retry. Every write path is safe to repeat.

| Where | Mechanism | Tested by |
|---|---|---|
| **Client → bet-service** | The client generates an `Idempotency-Key` (UUID) per submission, and it becomes the bet's **primary key**. A retry with the same key and body returns the original bet (200); the same key with a different body returns 422. | `retriedRequestWithSameKey…`, `concurrentDoubleSubmit…`, E2E, k6 replay check |
| **Kafka → any consumer** | **Inbox:** the handler's first statement, in its own transaction, is `INSERT INTO processed_event (event_id, consumer) ON CONFLICT DO NOTHING`. Zero rows inserted means "seen it", and the handler returns. The insert and the business change commit together. | `duplicateReservationEvent…`, `stakeIsReservedOnce…`, `payoutIsCreditedOnce…` |
| **Wallet ledger** | `UNIQUE (reference_id, entry_type)`: one `STAKE` and at most one `PAYOUT` per bet, ever. Even if a producer bug re-emitted a bet under a **new** eventId (so the inbox can't help), the second ledger insert does nothing and the balance is untouched. | `stakeIsReservedOnce_evenWhenTheRelayResendsUnderANewEventId` |

**Check-then-insert is not enough.** Two requests with the same key can both find no existing
bet and both try to insert. The code does check first (so the common retry is cheap), but
correctness comes from the **primary-key constraint**: exactly one insert wins. The loser's
transaction rolls back, and `BetService` catches the `DataIntegrityViolationException` and answers
from a fresh transaction with the winner's bet. Opening an account works the same way:
`INSERT … ON CONFLICT DO NOTHING` returns 1 for exactly one caller, and only that caller grants
the starting credit. (The owner's earlier project hit a check-then-create race on Pub/Sub topic
creation; this design avoids that class of bug by construction.)

Natural idempotency where it exists: the UI's price board applies a price only if its `version`
is newer, so replays and out-of-order delivery are harmless without any bookkeeping.

## 3. The placement saga and its consistency model

Placing a bet spans two services that each own their data, so there is no distributed transaction.
It is a **choreographed saga**:

```
bet-service:    PENDING  ── bet.placed ──▶
wallet-service:                           reserve stake ── wallet.reservation ──▶
bet-service:                                                                    ACCEPTED | REJECTED
```

* **PENDING is a real, visible state.** The API answers `202 Accepted` with a PENDING bet, and the
  UI shows it until the wallet answers (usually within tens of milliseconds). The system is
  **eventually consistent** between bet and wallet, and that's explicit in the API.
* **Why the stake is debited at placement, not settlement:** a user cannot place bets worth more
  than their balance, because the debit happens under a row lock (`SELECT … FOR UPDATE` on the
  account) and a `CHECK (balance >= 0)` backs it up.
* **No compensation step is needed** in the current flow: the wallet is the last participant that
  can fail, and when it rejects, nothing has been debited.
* **Settlement order.** `market.settled` grades only ACCEPTED bets. A bet still PENDING when its
  market settles is graded when its reservation arrives. Grading it earlier would let
  `bet.settled` reach the wallet before `bet.placed`, which would pay out a bet whose stake was
  never taken. The wallet also refuses (and dead-letters) a payout with no matching STAKE entry,
  as a second guard.

### Price re-validation: where the price comes from

This decision changed during development (see **Bug 3**).

* **First version:** bet-service kept a local projection of `odds.changed` and validated the
  quoted price against it. Placement worked without odds-service, with no cross-service call on
  the hot path.
* **What E2E testing showed:** a price change takes up to a few hundred milliseconds to travel outbox → Kafka →
  projection. A bet placed inside that window was struck at a price odds-service had already
  withdrawn. For a sportsbook that's a real liability: when odds shorten, the bettor gets a
  price that's no longer offered.
* **Current version:** at placement, bet-service calls `GET /selections/{id}` on odds-service (the
  source of truth) with a 1-second timeout, **outside** any database transaction, and **fails
  closed**: if odds-service can't answer, the bet is refused with `503 PRICE_UNAVAILABLE`. It never
  falls back to a cached guess. Retries of an already-placed bet are answered from bet-service's
  own table without calling odds-service.
* **Trade-off accepted:** bet placement now depends on odds-service being up. That's the right
  trade for the decision that commits money; everything that isn't "strike this bet now"
  (market state, live odds in the UI) stays event-driven.

The policy itself is the bettor's choice, the same three options real books offer: *never accept
a change*, *accept higher odds only* (the default), *accept any odds*. A bet is always struck at
the **current** price, never at a stale one, even when the stale one would be better for the
bettor.

## 4. Failure handling in consumers

* `DefaultErrorHandler` retries a failing record 3 times, 500 ms apart (covering a database blip or
  a rebalance), then publishes it to `<topic>.DLT`, so one poison message can't block its
  partition forever.
* `MalformedEventException` (unparseable JSON) is **non-retryable**: it goes straight to the DLT.
* Offsets are committed per record **after** the handler's transaction commits
  (`ack-mode: record`). A crash in between replays the record, and the inbox absorbs it.
* Dead-letter topics are declared with the same partition count as their source topic, because
  the recoverer writes to the same partition number.

## 5. Live updates: SSE through a stateless gateway

* **SSE, not WebSocket:** traffic is one-way, `EventSource` reconnects by itself, and it's plain
  HTTP through nginx and any ingress. nginx needs `proxy_buffering off` and a long read timeout,
  and the gateway sends a heartbeat comment every 15 s so idle proxies don't cut the connection.
* **Broadcast consumer groups:** each gateway replica uses its own group id
  (`gateway-stream-<uuid>`, starting at `latest`), so every replica sees every event. See
  ARCHITECTURE.md for why a shared group would be wrong.
* **Snapshot + deltas:** the UI loads markets, bets and balance over REST, then applies stream
  events on top. Price events carry a version, and the UI ignores anything not newer than what it
  shows. A slow browser gets its events dropped (bounded per-subscriber buffer) instead of slowing
  the Kafka consumer for everyone; it resyncs on reconnect.
* **REST first, stream second** (Bug 5): the page must work with the stream blocked. Live
  updates are an enhancement on top.

## 6. Money

* `BigDecimal` / `NUMERIC` end to end. Jackson reads floats as `BigDecimal`
  (`USE_BIG_DECIMAL_FOR_FLOATS`), and the contract schemas reject money sent as strings.
* Payout = stake × decimal odds, **rounded down** to the cent, in one place (`Bet.potentialPayout`).
  The UI uses the same rule so the "potential return" it shows matches what is paid.
* The wallet's balance column is a cached sum of an **append-only ledger**; every entry records
  `balance_after`, so the history can be audited.

## 7. Smaller decisions

* **JSON strings on Kafka, not Spring's `JsonSerializer`:** no Java class names in headers, so a
  refactor (or a consumer in another language) can't break on a type header.
* **Topics declared by the services, broker auto-create off:** otherwise whichever client touched
  a topic first would create it with broker defaults.
* **Wallet uses `JdbcTemplate`, not JPA:** for money, every lock and constraint should be visible
  in the code.
* **Flyway migrations are append-only:** removing the price projection was a new
  `V2__drop_price_projection.sql`, not an edit to V1.
* **Liveness ignores the DB, readiness includes it**, so a database outage takes pods out of
  rotation instead of restart-looping them.

---

## Bugs found while building it

Each entry has the symptom, the root cause, the fix, and the test that now guards it. They are
in the order they were found.

### Bug 1: Testcontainers couldn't talk to Docker Engine 29

* **Symptom:** every integration test failed with "Could not find a valid Docker environment",
  even though `docker ps` worked.
* **Root cause:** Spring Boot 3.5.4 manages Testcontainers 1.21.3, whose Docker client defaults to
  API version 1.32. Docker Engine 29 refuses anything older than 1.40 ("client version 1.32 is too
  old"). The error only appears in the strategy-by-strategy debug log, not in the exception.
* **Fix:** override `testcontainers.version` to 1.21.4 in the parent POM; it negotiates the API
  version.
* **Lesson:** dependency versions managed by a framework BOM can lag the infrastructure they talk
  to; read the full diagnostic log, not just the top exception.

### Bug 2: odds-service crashed on startup, but only in its container

* **Symptom:** `docker compose up` failed: odds-service exited with
  `No implementation of the random number generator algorithm "L32X64MixRandom" is available`.
  All tests were green.
* **Root cause:** the odds simulator used `RandomGenerator.getDefault()`, which looks the algorithm
  up through a `ServiceLoader`. That lookup worked on the development JDK and failed in the
  container's runtime. The integration tests never saw it because every one of them **turned the
  simulator off** to keep prices still.
* **Fix:** use `ThreadLocalRandom` (part of `java.base`, no lookup).
* **Guarded by:** `OddsSimulatorStartupIT`, which boots the app with the simulator **on** and
  waits for it to publish price moves.
* **Lesson:** a test configuration that disables a component also stops testing it. Keep at least
  one test that runs the real production configuration.

### Bug 3: bets could be struck at a price that had already been withdrawn (design bug)

* **Symptom:** an E2E test changed a price, then placed a bet with policy *never accept a change*,
  expecting a 409. Intermittently the bet was accepted at the **old** price.
* **Root cause:** bet-service validated against its local Kafka projection of prices. The test
  placed the bet inside the outbox → Kafka → projection window (up to a few hundred milliseconds), so the projection
  still held the old price. Nothing was broken: this was the eventual-consistency window, and it
  sat on the one decision that must be strongly consistent.
* **Fix:** placement asks odds-service for the current price synchronously and fails closed. The
  price projection and its table were removed (forward migration `V2`). See §3 for the trade-off.
* **Guarded by:** `BetLifecycleIT.priceSourceDown_failsClosedWith503AndNothingStored`,
  `retryOfAnExistingBetIsAnsweredEvenWhileThePriceSourceIsDown`, the `odds-api.selection` HTTP
  contract on both sides, and the E2E `odds-change` specs, which are now deterministic.
* **Lesson:** the bug was a timing window that only a full-stack test could open. It's also why
  eventual consistency is a per-decision choice, not a system-wide one.

### Bug 4: clicking a price did nothing when the UI wasn't on localhost

* **Symptom:** in the Playwright container (UI at `http://frontend`), clicking a price never
  opened the bet slip. Clicking by hand on `http://localhost:3000` worked.
* **Root cause:** the slip generated its idempotency key with `crypto.randomUUID()`, which
  browsers only provide in **secure contexts** (HTTPS or localhost). On any other plain-HTTP origin
  (a LAN IP, a kind NodePort reached by hostname, an internal test host) it is `undefined`, and
  the click handler threw.
* **Fix:** `src/lib/uuid.ts` uses `crypto.randomUUID` when present and otherwise builds an RFC 4122
  v4 UUID from `crypto.getRandomValues`, which is available everywhere.
* **Guarded by:** `uuid.test.ts` (generates 500 UUIDs with `randomUUID` removed) and the whole E2E
  suite, which runs against a non-localhost origin.
* **Lesson:** "works on localhost" is a special case for browsers. Run E2E against a hostname
  the way it will really be served.

### Bug 5: the UI showed nothing if the live stream was blocked

* **Symptom:** an E2E test that deliberately blocks `/api/stream` (to simulate a stale client) saw
  no markets and no balance.
* **Root cause:** the page loaded its REST snapshot only when the stream sent `ready`. Anything
  that blocks SSE (some corporate proxies strip it) left the page empty.
* **Fix:** load the snapshot on mount, independently; reload it on every stream (re)connect to
  close gaps.
* **Guarded by:** the E2E `odds-change` specs, which run with the stream blocked and assert the
  balance and prices are shown.

### Bug 6: the load test's money check silently checked nothing

* **Symptom:** the first k6 run reported 100% of checks passing, but the reconciliation log said
  "0 wallets". The headline check was vacuously true.
* **Root cause:** the run id was `Date.now()` at the top of the script. k6 evaluates init code
  separately in every VU **and again for teardown**, so each got a different id, and teardown
  looked up user names that no VU had used.
* **Fix:** create the run id in `setup()` and pass it to the VUs and teardown through `data`.
  Teardown now **throws** if it reconciles zero wallets.
* **Lesson:** a test that can pass without checking anything is worse than no test. Assert that
  the check actually ran.

### Bug 7: the gateway dropped query parameters

* **Symptom:** once Bug 6 was fixed, the reconciliation reported 91 of 117 wallets wrong. That
  looked like lost updates under load.
* **Root cause:** not the wallet. The gateway's `/api/bets` route forwarded only `userId`, so
  `limit=200` was dropped and every history came back capped at the default 50 bets. The
  reconciliation was summing an incomplete list. (Users were also bucketed at 100 bets each, so
  one page is always a complete history.)
* **Fix:** forward `limit` on the bets and ledger routes. With it, 132/132 wallets reconcile
  across 10,682 bets.
* **Guarded by:** `ProxyControllerTest.forwardsHistoryLimit_regressionForTruncatedReconciliation`.
* **Lesson:** before blaming the system under test, verify the measurement.

### Bug 8: `docker compose run` silently changed the stack under test

* **Symptom:** E2E price assertions flaked; prices were moving although the stack had been started
  with `ODDS_SIMULATOR_ENABLED=false`.
* **Root cause:** `docker compose --profile e2e run e2e` re-evaluated the dependencies of the e2e
  service without that variable set, decided odds-service's config had changed, and **recreated**
  it with the simulator on.
* **Fix:** run test containers with `--no-deps` (now in every documented command and in CI).

### Bug 9: first Kubernetes deploy restarted every service once

* **Symptom:** on a fresh kind cluster all pods became ready, but each application pod showed
  `RESTARTS 1`.
* **Root cause:** the services started before their PostgreSQL accepted connections; Flyway failed
  fast, the container exited, and Kubernetes restarted it. Harmless, but noisy, and it hides real
  crash loops.
* **Fix:** an init container (`pg_isready` loop) per service. A fresh deploy now reaches ready with
  zero restarts.

### Bug 10: a double submit could be accepted twice (found by the first CI run)

* **Symptom:** green on every local run, but on the first GitHub Actions run
  `BetLifecycleIT.concurrentDoubleSubmit_createsExactlyOneBet` failed. Eight concurrent requests
  with one Idempotency-Key got `[202, 202]` plus six 200s, when exactly one 202 was expected.
* **Root cause:** the bet's primary key is the client's Idempotency-Key, so the id is assigned
  before saving. Spring Data decides between `persist` and `merge` by asking whether the entity is
  new. With an assigned id, no `@Version` and no `Persistable`, it assumes "not new" and calls
  `merge()`. `merge()` SELECTs first, then INSERTs if the row is absent or UPDATEs it if present.
  So when a request passed the existence check just before the winner committed, and its `merge()`
  SELECT ran just after, it found the winner's row, quietly **updated** it, returned 202 and wrote
  a **second `bet.placed`** to the outbox. The primary-key safety net never fired because no
  INSERT was attempted. The window is a few milliseconds wide; the CI runner's timing hit it and
  the laptop's didn't.
* **Impact if shipped:** a duplicate `bet.placed` for one bet. The wallet would still have debited
  once, because its ledger has `UNIQUE (reference_id, entry_type)` and
  `sameBetReEmittedWithNewEventId_isDebitedOnce` covers exactly that case. But the bet-service
  contract ("one key, one bet, one event") was broken.
* **Fix:** `Bet` implements `Persistable<UUID>`, with a transient `isNew` flag that is set by the
  constructor and cleared by `@PostLoad`/`@PostPersist`. Saving a new bet is now always an INSERT,
  and a duplicate key always fails on the primary key, where `BetService` turns it into a replay.
* **Guarded by:** `BetLifecycleIT.savingANewBetWithAnExistingKey_failsInsteadOfOverwriting`, a
  deterministic version of the race (it fails on the old code with "Expecting code to raise a
  throwable"), plus the original concurrent test.
* **Lesson:** a concurrency test that passes locally hasn't proved the absence of the race, only
  that this machine's timing didn't open it. When an idempotency guarantee rests on a constraint,
  check that the ORM actually issues the statement that hits the constraint.

### Observed, not a bug: recovery from a 4-minute VM freeze

During one load run the local VM was suspended for about four minutes (HikariCP logged a
52-second "clock leap"; the Kafka broker missed its controller heartbeat for 232 s). When it
resumed, the broker re-elected itself, consumer groups rebalanced, and the outbox relay re-sent
the batch it had been waiting on ("Kafka did not acknowledge outbox batch, will retry"), all
without a restart. Five HTTP requests failed during the freeze. That run's reconciliation can't be
trusted either way (Bug 7 was still present), so it was discarded; the clean rerun is the one
reported in TESTING.md. A deliberate fault-injection test (pause Kafka mid-run, then reconcile)
would turn this observation into evidence and is a sensible next step.
