export interface Selection {
  id: string
  name: string
  price: number
  version: number
}

export interface Market {
  id: string
  name: string
  sport: string
  startsAt: string
  status: 'OPEN' | 'SETTLED'
  winningSelectionId: string | null
  selections: Selection[]
}

export type BetStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'WON' | 'LOST'

export interface Bet {
  id: string
  userId: string
  marketId: string
  selectionId: string
  stake: number
  requestedPrice: number
  price: number
  status: BetStatus
  rejectReason: string | null
  payout: number | null
  potentialPayout: number
  priceMoved: boolean
  createdAt: string
  updatedAt: string
}

export interface Account {
  userId: string
  balance: number
}

export type PriceChangePolicy = 'NONE' | 'HIGHER' | 'ANY'

/** Wire shapes of the SSE events (same JSON as the Kafka topics). */
export interface OddsChangedEvent {
  marketId: string
  selectionId: string
  previousPrice: number | null
  price: number
  version: number
}

export interface MarketSettledEvent {
  marketId: string
  winningSelectionId: string
}

export interface BetStatusEvent {
  betId: string
  status: BetStatus
  price: number | null
  payout: number | null
  reason: string | null
}

export interface BalanceChangedEvent {
  balance: number
  delta: number
  reason: string
}
