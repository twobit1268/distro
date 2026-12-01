// k6 load test: many users placing bets at once through the gateway.
//
//   docker compose --profile load run --rm --no-deps k6                    # default "load" profile
//   docker compose --profile load run --rm --no-deps -e PROFILE=smoke k6   # 20-second CI gate
//
// It measures latency and errors, and it also checks the money at the end: once every bet has
// left PENDING, each user's wallet balance must equal 1000 minus the stakes of their accepted bets.
// A load test that only looks at latency would miss a lost update or a double debit under concurrency.

import http from 'k6/http'
import { check, sleep } from 'k6'
import { Counter, Trend } from 'k6/metrics'
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js'

const BASE = __ENV.BASE_URL || 'http://localhost:8080'
const PROFILE = __ENV.PROFILE || 'load'
const STAKE = 1
// Each user places at most this many bets, so the reconciliation can read a user's whole history
// in one page (the bets API returns at most 200).
const BETS_PER_USER = 100

const profiles = {
  smoke: { executor: 'constant-vus', vus: 5, duration: '20s' },
  load: {
    executor: 'ramping-vus',
    startVUs: 0,
    stages: [
      { duration: '20s', target: 25 },
      { duration: '40s', target: 50 },
      { duration: '20s', target: 0 },
    ],
  },
}

export const options = {
  scenarios: { bettors: profiles[PROFILE] },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:place_bet}': ['p(95)<500', 'p(99)<1000'],
    'http_req_duration{name:markets}': ['p(95)<300'],
    checks: ['rate>0.99'],
    replay_mismatch: ['count==0'],
  },
}

const placeLatency = new Trend('place_bet_latency', true)
const replayMismatch = new Counter('replay_mismatch')
const maxVus = PROFILE === 'smoke' ? 5 : 50

// The run id must be created in setup() and passed along. Init code runs separately in every VU
// and again for teardown, so a Date.now() at the top of the file gives each of them a different
// id. The first version did exactly that, and the reconciliation silently checked zero wallets.
export function setup() {
  const markets = http.get(`${BASE}/api/markets`).json()
  const selections = markets.filter((m) => m.status === 'OPEN').flatMap((m) => m.selections)
  if (selections.length === 0) throw new Error('no open markets')
  return { selections, run: __ENV.RUN_ID || `${Date.now()}` }
}

const userName = (run, vu, bucket) => `k6-${run}-${vu}-${bucket}`

export default function ({ selections, run }) {
  const user = userName(run, __VU, Math.floor(__ITER / BETS_PER_USER))
  http.get(`${BASE}/api/markets`, { tags: { name: 'markets' } })

  const sel = selections[Math.floor(Math.random() * selections.length)]
  const key = uuidv4()
  const body = JSON.stringify({ selectionId: sel.id, stake: STAKE, quotedPrice: sel.price, acceptPriceChange: 'ANY' })
  const params = { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key }, tags: { name: 'place_bet' } }

  const res = http.post(`${BASE}/api/bets?userId=${user}`, body, params)
  placeLatency.add(res.timings.duration)
  check(res, { 'bet placed (202)': (r) => r.status === 202 })

  // One in ten requests is retried with the same key, like a client that timed out. It must get
  // the original bet back, not a new one.
  if (Math.random() < 0.1 && res.status === 202) {
    const retry = http.post(`${BASE}/api/bets?userId=${user}`, body, { ...params, tags: { name: 'replay' } })
    const same = retry.status === 200 && retry.json('id') === res.json('id')
    if (!same) replayMismatch.add(1)
    check(retry, { 'replay returns original bet': () => same })
  }
  sleep(0.2)
}

export function teardown({ run }) {
  // Wait for the saga to finish (no PENDING bets), then reconcile each user's money.
  let users = 0
  let totalBets = 0
  let mismatches = 0
  for (let vu = 1; vu <= maxVus; vu++) {
   for (let bucket = 0; ; bucket++) {
    const user = userName(run, vu, bucket)
    let bets = []
    for (let i = 0; i < 30; i++) {
      bets = http.get(`${BASE}/api/bets?userId=${user}&limit=200`).json()
      if (!bets.some((b) => b.status === 'PENDING')) break
      sleep(1)
    }
    if (bets.length === 0) break
    users++
    totalBets += bets.length
    const accepted = bets.filter((b) => b.status === 'ACCEPTED').reduce((sum, b) => sum + b.stake, 0)
    const balance = http.get(`${BASE}/api/wallet?userId=${user}`).json('balance')
    const expected = Math.round((1000 - accepted) * 100) / 100
    check(null, {
      [`no bet stuck in PENDING`]: () => !bets.some((b) => b.status === 'PENDING'),
      [`wallet reconciles with accepted bets`]: () => Math.abs(balance - expected) < 0.001,
    })
    if (Math.abs(balance - expected) >= 0.001) {
      mismatches++
      console.error(`${user}: balance ${balance}, expected ${expected} from ${bets.length} bets`)
    }
   }
  }
  console.log(`reconciliation: ${users} wallets, ${totalBets} bets, ${mismatches} mismatches`)
  // A reconciliation that checked nothing is a failure, not a pass.
  if (users === 0) throw new Error('reconciliation found no wallets to check')
  if (mismatches > 0) throw new Error(`${mismatches} wallets do not reconcile`)
}
