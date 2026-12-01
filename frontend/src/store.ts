import { reactive } from 'vue'
import { api, ApiError } from './api'
import { applyOddsChange, type Movement } from './lib/odds'
import { uuid } from './lib/uuid'
import type {
  BalanceChangedEvent, Bet, BetStatusEvent, Market, MarketSettledEvent, OddsChangedEvent, PriceChangePolicy,
} from './types'

export interface SlipItem {
  marketId: string
  marketName: string
  selectionId: string
  selectionName: string
  /** The price the user has agreed to. Sent to the server as quotedPrice. */
  quotedPrice: number
  /** The live price; differs from quotedPrice when the odds moved while the slip was open. */
  currentPrice: number
  stake: number
  policy: PriceChangePolicy
  /**
   * One key per distinct submission. Retrying the same submission (say, after a network error)
   * reuses it, so the server can recognise the retry. Changing stake or price makes a new one.
   */
  idempotencyKey: string
  state: 'idle' | 'placing' | 'priceChanged'
  error: string | null
}

export interface Toast {
  id: number
  kind: 'info' | 'success' | 'error'
  text: string
}

function initialUser(): string {
  const fromUrl = new URLSearchParams(location.search).get('user')
  if (fromUrl) {
    localStorage.setItem('distro.user', fromUrl)
    return fromUrl
  }
  return localStorage.getItem('distro.user') ?? 'alice'
}

export const state = reactive({
  userId: initialUser(),
  markets: [] as Market[],
  bets: [] as Bet[],
  balance: null as number | null,
  connection: 'connecting' as 'connecting' | 'live' | 'offline',
  flashes: {} as Record<string, Movement>,
  slip: null as SlipItem | null,
  toasts: [] as Toast[],
})

let toastSeq = 0
export function toast(kind: Toast['kind'], text: string) {
  const id = ++toastSeq
  state.toasts.push({ id, kind, text })
  setTimeout(() => (state.toasts = state.toasts.filter((t) => t.id !== id)), 5000)
}

export async function refreshAll() {
  const [markets, bets, wallet] = await Promise.all([
    api.markets(),
    api.bets(state.userId),
    api.wallet(state.userId),
  ])
  state.markets = markets
  state.bets = bets
  state.balance = wallet.balance
  if (state.slip) {
    const sel = findSelection(state.slip.selectionId)
    if (sel) state.slip.currentPrice = sel.price
  }
}

function findSelection(selectionId: string) {
  for (const m of state.markets) {
    const s = m.selections.find((x) => x.id === selectionId)
    if (s) return s
  }
  return undefined
}

// ---- live stream ----

let source: EventSource | null = null

/**
 * Load the snapshot over REST straight away, then open the live stream. The first version only
 * loaded data when the stream said "ready", so a blocked or failing stream (some proxies strip
 * SSE) left the page empty. Live updates are an enhancement on top of REST, not a precondition.
 */
export function start() {
  refreshAll().catch(() => toast('error', 'Could not load data'))
  connectStream()
}

export function connectStream() {
  source?.close()
  state.connection = 'connecting'
  source = new EventSource(`/api/stream?userId=${encodeURIComponent(state.userId)}`)

  // "ready" arrives on every (re)connect. Reloading the snapshot then closes any gap left while
  // the stream was down, because the stream itself starts from "now" and does not replay.
  source.addEventListener('ready', () => {
    state.connection = 'live'
    refreshAll().catch(() => toast('error', 'Could not load data'))
  })
  source.addEventListener('odds', (e) => onOdds(JSON.parse((e as MessageEvent).data)))
  source.addEventListener('market', (e) => onMarketSettled(JSON.parse((e as MessageEvent).data)))
  source.addEventListener('bet', (e) => onBetStatus(JSON.parse((e as MessageEvent).data)))
  source.addEventListener('balance', (e) => onBalance(JSON.parse((e as MessageEvent).data)))
  source.onerror = () => {
    // EventSource retries by itself; this only drives the status badge.
    state.connection = 'offline'
  }
}

const flashTimers: Record<string, ReturnType<typeof setTimeout>> = {}

function onOdds(e: OddsChangedEvent) {
  const movement = applyOddsChange(state.markets, e)
  if (movement) {
    state.flashes[e.selectionId] = movement
    clearTimeout(flashTimers[e.selectionId])
    flashTimers[e.selectionId] = setTimeout(() => delete state.flashes[e.selectionId], 1500)
  }
  if (state.slip?.selectionId === e.selectionId) {
    const sel = findSelection(e.selectionId)
    if (sel) state.slip.currentPrice = sel.price
  }
}

function onMarketSettled(e: MarketSettledEvent) {
  const market = state.markets.find((m) => m.id === e.marketId)
  if (market) {
    market.status = 'SETTLED'
    market.winningSelectionId = e.winningSelectionId
  }
  if (state.slip?.marketId === e.marketId) {
    state.slip.error = 'This market has settled.'
  }
}

function onBetStatus(e: BetStatusEvent) {
  const bet = state.bets.find((b) => b.id === e.betId)
  if (!bet) {
    api.bets(state.userId).then((b) => (state.bets = b))
    return
  }
  if (bet.status === e.status) return
  bet.status = e.status
  if (e.price != null) bet.price = e.price
  if (e.payout != null) bet.payout = e.payout
  if (e.reason) bet.rejectReason = e.reason
  if (e.status === 'ACCEPTED') toast('success', 'Bet accepted')
  if (e.status === 'REJECTED') toast('error', `Bet rejected: ${e.reason ?? 'unknown reason'}`)
  if (e.status === 'WON') toast('success', `Bet won! Paid ${e.payout?.toFixed(2)}`)
  if (e.status === 'LOST') toast('info', 'Bet lost')
}

function onBalance(e: BalanceChangedEvent) {
  state.balance = e.balance
}

// ---- bet slip ----

export function addToSlip(market: Market, selectionId: string) {
  const sel = market.selections.find((s) => s.id === selectionId)
  if (!sel || market.status !== 'OPEN') return
  state.slip = {
    marketId: market.id,
    marketName: market.name,
    selectionId: sel.id,
    selectionName: sel.name,
    quotedPrice: sel.price,
    currentPrice: sel.price,
    stake: state.slip?.stake ?? 10,
    policy: state.slip?.policy ?? 'HIGHER',
    idempotencyKey: uuid(),
    state: 'idle',
    error: null,
  }
}

/** The user agrees to the latest price. That is a new submission, so it gets a new key. */
export function acceptCurrentPrice() {
  if (!state.slip) return
  state.slip.quotedPrice = state.slip.currentPrice
  state.slip.idempotencyKey = uuid()
  state.slip.state = 'idle'
  state.slip.error = null
}

export function newSubmission() {
  if (state.slip) state.slip.idempotencyKey = uuid()
}

export async function placeBet() {
  const slip = state.slip
  if (!slip || slip.state === 'placing') return
  slip.state = 'placing'
  slip.error = null
  try {
    const bet = await api.placeBet(state.userId, slip.idempotencyKey, {
      selectionId: slip.selectionId,
      stake: slip.stake,
      quotedPrice: slip.quotedPrice,
      acceptPriceChange: slip.policy,
    })
    // The SSE "bet" event can arrive before this response; keep whichever status is further on.
    const existing = state.bets.find((b) => b.id === bet.id)
    if (!existing) state.bets.unshift(bet)
    toast('info', bet.priceMoved
      ? `Odds moved: bet placed at ${bet.price.toFixed(2)} instead of ${bet.requestedPrice.toFixed(2)}`
      : 'Bet placed, waiting for wallet')
    state.slip = null
  } catch (e) {
    if (e instanceof ApiError && e.code === 'PRICE_CHANGED') {
      slip.currentPrice = Number(e.body.currentPrice)
      slip.state = 'priceChanged'
      return
    }
    slip.state = 'idle'
    slip.error = e instanceof Error ? e.message : String(e)
  }
}
