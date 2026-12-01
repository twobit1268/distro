import type { Account, Bet, Market, PriceChangePolicy } from './types'

/** A non-2xx answer. The services reply with RFC 7807 problem details, kept here as `body`. */
export class ApiError extends Error {
  readonly status: number
  readonly body: Record<string, unknown>

  constructor(status: number, body: Record<string, unknown>) {
    super(String(body.detail ?? body.title ?? `HTTP ${status}`))
    this.status = status
    this.body = body
  }

  get code(): string | undefined {
    return this.body.code as string | undefined
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...(init?.headers ?? {}) },
  })
  const text = await res.text()
  const json = text ? JSON.parse(text) : {}
  if (!res.ok) throw new ApiError(res.status, json)
  return json as T
}

const q = (userId: string) => `userId=${encodeURIComponent(userId)}`

export const api = {
  markets: () => request<Market[]>('/api/markets'),
  bets: (userId: string) => request<Bet[]>(`/api/bets?${q(userId)}`),
  wallet: (userId: string) => request<Account>(`/api/wallet?${q(userId)}`),

  placeBet: (
    userId: string,
    idempotencyKey: string,
    body: { selectionId: string; stake: number; quotedPrice: number; acceptPriceChange: PriceChangePolicy },
  ) =>
    request<Bet>(`/api/bets?${q(userId)}`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify(body),
    }),

  setPrice: (selectionId: string, price: number) =>
    request(`/api/admin/selections/${encodeURIComponent(selectionId)}/price`, {
      method: 'PUT',
      body: JSON.stringify({ price }),
    }),

  settle: (marketId: string, winningSelectionId: string) =>
    request(`/api/admin/markets/${encodeURIComponent(marketId)}/settle`, {
      method: 'POST',
      body: JSON.stringify({ winningSelectionId }),
    }),
}
