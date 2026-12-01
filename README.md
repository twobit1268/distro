# distro: an event-driven sports-betting workflow platform

A small but real distributed system: four Spring Boot services, Kafka, a database per service, a
Vue 3 UI with live odds, and a test suite that covers every layer from JUnit to Playwright to k6.
The domain is a play-money sportsbook with fictional teams. No real money and no real events.

> **How this was built.** This project was built with AI-assisted development (Claude Code).
> David Lucero directed the design and reviewed and verified the result. Everything described here
> was run end to end locally (docker compose, a kind cluster, every test layer). It has **not**
> been deployed to production. The bugs found while building it, and their root causes, are
> written up in [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md#bugs-found-while-building-it).

![UI: live odds board, bet slip showing an odds change, bet history and wallet](docs/img/ui.jpg)

## What it does

| Workflow | What happens |
|---|---|
| **Live odds** | odds-service moves prices (a simulator plays the trading feed). Each change goes outbox → Kafka → gateway → Server-Sent Events, and the UI flashes the price up or down without a reload. |
| **Place a bet** | The bet slip sends the price the user saw. bet-service asks odds-service for the current price and **re-validates**: same price → accept; moved → accept at the new price or reject, depending on the user's choice (*never / higher only / any*). |
| **Reserve the stake** | bet-service publishes `bet.placed`; wallet-service debits the stake (or rejects for insufficient funds); bet-service moves the bet to `ACCEPTED`/`REJECTED`. This is a choreographed saga. |
| **Settle** | A market result produces `market.settled`; bet-service grades bets and publishes `bet.settled`; wallet-service credits winnings **exactly once**, however often the event is redelivered. |

## Architecture

```mermaid
flowchart LR
    UI["Vue 3 UI<br/>(nginx)"] -- "REST + SSE" --> GW["gateway<br/>(BFF, WebFlux)"]
    GW -- REST --> ODDS["odds-service"]
    GW -- REST --> BET["bet-service"]
    GW -- REST --> WAL["wallet-service"]
    BET -- "GET /selections/{id}<br/>price check" --> ODDS

    ODDS --- ODB[("odds DB")]
    BET --- BDB[("bets DB")]
    WAL --- WDB[("wallet DB")]

    subgraph K["Kafka"]
      T1(["odds.changed"]) ~~~ T2(["market.settled"]) ~~~ T3(["bet.placed"]) ~~~ T4(["wallet.reservation"])
      T5(["bet.settled"]) ~~~ T6(["bet.status"]) ~~~ T7(["wallet.balance-changed"])
    end

    ODDS -- outbox --> T1 & T2
    BET -- outbox --> T3 & T5 & T6
    WAL -- outbox --> T4 & T7
    T2 --> BET
    T4 --> BET
    T3 & T5 --> WAL
    T1 & T2 & T6 & T7 --> GW
```

* Every service owns its database. No service reads another's tables.
* Every event is written to a **transactional outbox** in the same DB transaction as the state
  change, then relayed to Kafka. Every consumer is **idempotent** (inbox table + DB constraints).
* The gateway holds no business logic. It gives the browser one origin and fans Kafka events out
  over SSE.

Details, sequence diagrams and data ownership are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Run it

### With docker compose (one command)

Requirements: Docker with Compose v2 (Docker Desktop, Colima or OrbStack). Nothing else; the
build runs inside Docker.

```bash
docker compose up --build
```

Then open **http://localhost:3000**. The first build downloads Maven and npm dependencies and takes a
few minutes; later builds are cached.

| URL | What |
|---|---|
| http://localhost:3000 | UI |
| http://localhost:8080/api/markets | gateway |
| http://localhost:8081, :8082, :8083 | odds, bet, wallet services (`/actuator/health`) |
| localhost:9094 | Kafka (external listener) |
| localhost:5433, 5434, 5435 | PostgreSQL for odds, bets, wallet |

Things to try in the UI: switch users with the box at the top (each new user gets 1,000 play
credits), click a price, change the odds from the **Trader console**, and settle a market to
watch the balance update live.

To keep prices still (as the E2E tests need):

```bash
ODDS_SIMULATOR_ENABLED=false docker compose up --build
```

### On Kubernetes (kind)

Requirements: Docker, [kind](https://kind.sigs.k8s.io/) and kubectl.

```bash
./scripts/kind-up.sh
```

This builds the images, creates a kind cluster named `distro`, loads the images, applies
`deploy/k8s` (kustomize) and waits for every rollout. Open **http://localhost:8088**.

The manifests define Deployments, StatefulSets (Kafka, three PostgreSQL), Services, ConfigMaps,
Secrets, startup/readiness/liveness probes, init containers that wait for the database, and
resource requests and limits. bet-service, wallet-service and the gateway run **two replicas** each,
on purpose; see [ARCHITECTURE.md](docs/ARCHITECTURE.md#running-more-than-one-replica).

On minikube, build the images into minikube's Docker (`eval $(minikube docker-env)` then
`docker compose build`), run `kubectl apply -k deploy/k8s`, then `minikube service frontend -n distro`.

```bash
kind delete cluster --name distro   # tear down
```

## Tests

| Layer | Tooling | Count | Run |
|---|---|---|---|
| Unit + contract | JUnit 5, AssertJ, Vitest | 65 Java (plus a 200-run property test) + 15 TS | `mvn test`, `cd frontend && npm test` |
| (contract part) | JSON Schema per topic and HTTP API | 8 schemas, checked from both sides | part of `mvn test` |
| Integration | Testcontainers (PostgreSQL 16, Kafka 3.8) | 23 | `mvn verify` |
| End to end | Playwright through the real UI and stack | 10 | `docker compose --profile e2e run --rm --no-deps e2e` |
| Load | k6, with an end-of-run money reconciliation | smoke + load profiles | `docker compose --profile load run --rm --no-deps k6` |

CI ([.github/workflows/ci.yml](.github/workflows/ci.yml)) runs every layer as a gate: backend and
frontend jobs first, then the compose E2E job (Playwright + k6 smoke) and a kind deployment job.

The full guide (what each layer catches, how to run it, and why) is in [docs/TESTING.md](docs/TESTING.md).

## Repository layout

```
services/
  platform-common/   event types, transactional outbox, inbox, Kafka defaults (shared library)
  event-contracts/   JSON Schemas + canonical examples for every topic and the price API (test-scope)
  odds-service/      markets, selections, prices, results          (port 8081, odds DB)
  bet-service/       bets, price re-validation, saga, grading      (port 8082, bets DB)
  wallet-service/    accounts, append-only ledger, stake & payout  (port 8083, wallet DB)
  gateway/           BFF: REST pass-through + SSE fan-out           (port 8080, no DB)
frontend/            Vue 3 + Vite + TypeScript, served by nginx
e2e/                 Playwright tests
load/                k6 script
deploy/k8s/          Kubernetes manifests (kustomize)
deploy/kind/         kind cluster config
scripts/             kind-up.sh, smoke.sh
docs/                ARCHITECTURE.md, TESTING.md, HOW_IT_WORKS.md
```

## Tech

Java 21 · Spring Boot 3.5 · Spring Kafka · Spring Data JPA / JDBC · Flyway · PostgreSQL 16 ·
Apache Kafka 3.8 (KRaft) · Vue 3 · Vite · TypeScript · nginx · Docker · Kubernetes (kind) ·
JUnit 5 · Testcontainers · JSON Schema · Playwright · k6 · GitHub Actions

## Documentation

* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): services, topics, data ownership, sequence diagrams
* [docs/TESTING.md](docs/TESTING.md): the testing pyramid, what each layer catches, how to run each
* [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md): design decisions (idempotency, outbox, consistency
  trade-offs) and the bug log
