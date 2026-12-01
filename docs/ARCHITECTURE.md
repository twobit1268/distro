# Architecture

This document describes what runs, who owns which data, what goes over which topic, and how the
three main workflows move through the system. The *why* behind these choices is in
[HOW_IT_WORKS.md](HOW_IT_WORKS.md).

## Services

| Service | Owns | Exposes | Produces | Consumes |
|---|---|---|---|---|
| **odds-service** | markets, selections, prices, results | `GET /markets`, `GET /selections/{id}`, `PUT /selections/{id}/price`*, `POST /markets/{id}/settle`* | `odds.changed`, `market.settled` | none |
| **bet-service** | bets and their lifecycle; a local record of settled markets | `POST /bets`, `GET /bets?userId=`, `GET /bets/{id}` | `bet.placed`, `bet.settled`, `bet.status` | `wallet.reservation`, `market.settled` |
| **wallet-service** | accounts, append-only ledger | `GET /accounts/{userId}`, `GET /accounts/{userId}/ledger` | `wallet.reservation`, `wallet.balance-changed` | `bet.placed`, `bet.settled` |
| **gateway** | nothing (stateless) | `/api/**` pass-through, `GET /api/stream` (SSE) | none | `odds.changed`, `market.settled`, `bet.status`, `wallet.balance-changed` |
| **frontend** | nothing | the UI (nginx; proxies `/api` to the gateway) | none | none |

\* Admin/demo endpoints that stand in for a trading feed and a results feed.

Shared code lives in two libraries:

* **platform-common**: the event records, `JsonCodec`, the transactional outbox (`OutboxWriter`,
  `OutboxRelay`), the inbox (`Inbox`), topic declarations and the Kafka error handler. Services
  get all of it through Spring Boot auto-configuration.
* **event-contracts**: one JSON Schema plus one canonical example per topic, and one for the
  odds-service price API. Test scope only; see [TESTING.md](TESTING.md#contract-tests).

## Data ownership

Each service has its own PostgreSQL instance (three containers in compose, three StatefulSets in
Kubernetes). Schemas are created and evolved only by each service's Flyway migrations
(`src/main/resources/db/migration`). Hibernate runs with `ddl-auto: validate`, so it checks the
schema but never changes it.

```mermaid
erDiagram
    MARKET ||--o{ SELECTION : has
    MARKET { varchar id PK
             varchar status "OPEN | SETTLED"
             varchar winning_selection_id }
    SELECTION { varchar id PK
                numeric price
                bigint version "bumps on every price change" }
```
<sub>odds DB</sub>

```mermaid
erDiagram
    BET { uuid id PK "= client Idempotency-Key"
          varchar status "PENDING | ACCEPTED | REJECTED | WON | LOST"
          numeric requested_price "what the user saw"
          numeric price "what the bet was struck at"
          numeric payout }
    MARKET_STATE { varchar market_id PK
                   varchar winning_selection_id }
```
<sub>bets DB. `market_state` is a local projection of `market.settled`.</sub>

```mermaid
erDiagram
    ACCOUNT ||--o{ LEDGER_ENTRY : has
    ACCOUNT { varchar user_id PK
              numeric balance "CHECK balance >= 0" }
    LEDGER_ENTRY { bigint id PK
                   varchar entry_type "INITIAL_GRANT | STAKE | PAYOUT"
                   numeric amount
                   varchar reference_id "UNIQUE (reference_id, entry_type)"
                   numeric balance_after }
```
<sub>wallet DB</sub>

Every database also has the two messaging tables from platform-common:

* `outbox_event`: events waiting to be published (`published_at IS NULL`).
* `processed_event (event_id, consumer)`: events this service has already handled.

## Topics

All topics have 3 partitions (dead-letter topics too) and are declared by the services at
startup; broker auto-creation is off.

| Topic | Key | Producer → consumers | Purpose |
|---|---|---|---|
| `odds.changed` | marketId | odds → gateway | price moved (carries a per-selection `version`) |
| `market.settled` | marketId | odds → bet, gateway | market has a result |
| `bet.placed` | betId | bet → wallet | reserve this stake |
| `wallet.reservation` | betId | wallet → bet | `RESERVED` or `REJECTED` (with reason) |
| `bet.settled` | betId | bet → wallet | `WON` (with payout) or `LOST` |
| `bet.status` | betId | bet → gateway | UI-facing lifecycle updates |
| `wallet.balance-changed` | userId | wallet → gateway | UI-facing balance updates |
| `<topic>.DLT` | same | Spring Kafka recoverer | records that failed every retry |

Keys decide ordering. Kafka orders messages within a partition only, so everything about one bet
(placed → reservation → settled) is keyed by `betId` and stays in order. Prices for one market stay
in order by `marketId`. Payloads are plain JSON (no class-name headers) and the schemas live in
`services/event-contracts/src/main/resources/contracts/`.

## Workflows

### Place a bet (with odds changing between quote and placement)

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant UI
    participant GW as gateway
    participant B as bet-service
    participant O as odds-service
    participant K as Kafka
    participant W as wallet-service

    U->>UI: click price 2.10, stake 10
    UI->>GW: POST /api/bets (Idempotency-Key, quotedPrice 2.10, policy HIGHER)
    GW->>B: POST /bets (X-User-Id)
    B->>B: bet with this key exists? → return it (200)
    B->>O: GET /selections/{id}
    O-->>B: price 2.25, OPEN
    Note over B: re-validate: 2.25 vs 2.10 with policy HIGHER → accept at 2.25<br/>(NONE → 409 PRICE_CHANGED, nothing stored)
    B->>B: one transaction: INSERT bet (PENDING) + outbox bet.placed + outbox bet.status
    B-->>UI: 202 {status PENDING, price 2.25, priceMoved true}
    B--)K: relay bet.placed
    K--)W: bet.placed
    W->>W: one transaction: inbox row, lock account, balance ≥ stake?<br/>ledger STAKE −10, outbox wallet.reservation RESERVED + balance-changed
    W--)K: relay wallet.reservation
    K--)B: wallet.reservation
    B->>B: one transaction: inbox row, PENDING → ACCEPTED, outbox bet.status
    B--)K: bet.status ACCEPTED, wallet.balance-changed
    K--)GW: (gateway's own consumer group)
    GW--)UI: SSE "bet" + "balance"
```

If the wallet rejects (insufficient funds), step 13 moves the bet to `REJECTED` with the reason
and no money moves. If odds-service doesn't answer within a second, bet-service returns
`503 PRICE_UNAVAILABLE`. It refuses to strike a bet at a price it couldn't verify.

### Odds change fan-out

```mermaid
sequenceDiagram
    autonumber
    participant S as Simulator / trader
    participant O as odds-service
    participant K as Kafka
    participant G1 as gateway replica 1
    participant G2 as gateway replica 2
    participant UI as Browsers

    S->>O: change price
    O->>O: one transaction: lock selection row, price & version+1, outbox odds.changed
    O--)K: relay (every 200 ms)
    par each replica has its own consumer group
        K--)G1: odds.changed
        G1--)UI: SSE "odds" to its connected browsers
    and
        K--)G2: odds.changed
        G2--)UI: SSE "odds" to its connected browsers
    end
    UI->>UI: apply only if version > shown version; flash ▲/▼
```

On connect (and every reconnect) the UI loads a REST snapshot, and the stream carries what changes
afterwards. The `version` check stops an event older than the snapshot from rolling a price back.

### Settlement

```mermaid
sequenceDiagram
    autonumber
    participant T as Trader console
    participant O as odds-service
    participant K as Kafka
    participant B as bet-service
    participant W as wallet-service

    T->>O: POST /markets/{id}/settle {winner}
    O->>O: market OPEN → SETTLED (exactly once), outbox market.settled
    O--)K: market.settled
    K--)B: market.settled
    B->>B: inbox row, record market_state, lock ACCEPTED bets in market,<br/>grade WON/LOST, outbox bet.settled + bet.status for each
    Note over B: PENDING bets are graded later, when their reservation arrives,<br/>so bet.settled never overtakes the stake debit
    B--)K: bet.settled (keyed by betId)
    K--)W: bet.settled
    W->>W: inbox row; WON → STAKE entry exists? → lock account,<br/>ledger PAYOUT (UNIQUE per bet) + balance-changed
```

Redelivering `bet.settled` any number of times credits the payout once. The inbox stops it
first, and the `UNIQUE (reference_id, entry_type)` constraint stops it again if the inbox were
bypassed. The integration test `payoutIsCreditedOnce_whenSettlementIsRedelivered` sends it three
times.

## Running more than one replica

The Kubernetes manifests run two replicas of bet-service, wallet-service and the gateway. Each
pattern below has to be right for that to work:

* **Outbox relay**: every replica polls `outbox_event` with `FOR UPDATE SKIP LOCKED`, so
  replicas take different rows instead of sending the same row twice.
* **Domain consumers** (`bet-service`, `wallet-service` groups): one consumer group per service,
  so Kafka splits partitions between replicas and each event is handled by one of them.
* **Gateway consumers**: the group id includes a random UUID, so each replica gets every event
  (broadcast). With a shared group, a browser connected to replica 1 would miss the half of the
  odds that Kafka assigned to replica 2. This group starts from `latest`, because the UI's REST
  snapshot covers history.
* **Wallet concurrency**: two bets for the same user can be on different partitions and so be
  handled by different replicas at the same time. `SELECT … FOR UPDATE` on the account row
  serialises them. `WalletIdempotencyIT.concurrentBetsCannotOverdrawTheAccount` fires 20 bets of
  100 at a 1,000 balance and checks that exactly 10 succeed.

## Deployment view

| Concern | compose | Kubernetes (`deploy/k8s`) |
|---|---|---|
| Start order | `depends_on: condition: service_healthy` | init container `wait-for-db`; probes gate traffic |
| Health | `curl /actuator/health/readiness` | startup + liveness (`/liveness`) + readiness (`/readiness`, includes DB) |
| Config | environment variables | ConfigMap per service, Secret per database |
| Kafka | single KRaft broker | single-broker StatefulSet (local clusters only) |
| Databases | 3 `postgres:16-alpine` containers | 3 StatefulSets with PVCs |
| UI access | `localhost:3000` | NodePort 30080 → `localhost:8088` via kind port mapping |

Liveness deliberately ignores the database and readiness includes it. A database outage should
take pods out of the Service, not make Kubernetes restart every pod in a loop.

## Deliberately out of scope

Authentication (the gateway trusts a `userId` parameter and turns it into `X-User-Id`; a real
system would take it from a verified token at that point), multi-broker Kafka, schema registry,
observability beyond Actuator, and anything involving real money.
