import type { Market, OddsChangedEvent } from '../types'

export type Movement = 'up' | 'down'

/**
 * Applies a live price to the board. Returns the movement, or null when the event is not newer
 * than what the board already shows.
 *
 * The version check matters: the UI loads a REST snapshot and opens the stream at about the same
 * time, so an event older than the snapshot can still arrive and must not roll the price back.
 */
export function applyOddsChange(markets: Market[], e: OddsChangedEvent): Movement | null {
  const market = markets.find((m) => m.id === e.marketId)
  const selection = market?.selections.find((s) => s.id === e.selectionId)
  if (!selection || e.version <= selection.version) return null
  const movement: Movement | null = e.price > selection.price ? 'up' : e.price < selection.price ? 'down' : null
  selection.price = e.price
  selection.version = e.version
  return movement
}

/** Stake times decimal odds, rounded down to the cent: the same rule as bet-service. */
export function potentialReturn(stake: number, price: number): number {
  if (!Number.isFinite(stake) || stake <= 0) return 0
  return Math.floor(Math.round(stake * price * 1000) / 10) / 100
}

export function formatMoney(n: number | null | undefined): string {
  return (n ?? 0).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

export function formatPrice(n: number): string {
  return n.toFixed(2)
}

/** Would the server accept a bet quoted at `quoted` if the price is now `current`? Mirrors PriceChangePolicy.java. */
export function policyAccepts(policy: 'NONE' | 'HIGHER' | 'ANY', quoted: number, current: number): boolean {
  if (quoted === current) return true
  if (policy === 'ANY') return true
  if (policy === 'HIGHER') return current > quoted
  return false
}
