import { expect, type APIRequestContext, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

export interface Selection { id: string; name: string; price: number; version: number }
export interface Market { id: string; name: string; status: string; selections: Selection[] }

/** Every test gets its own user, so wallets and bet histories never collide across parallel tests. */
export function freshUser(): string {
  return `e2e-${randomUUID().slice(0, 8)}`
}

export async function openAs(page: Page, user: string) {
  await page.goto(`/?user=${user}`)
  await expect(page.getByTestId('connection-status')).toHaveText('live')
  await expect(page.getByTestId('wallet-balance')).toContainText('1,000.00')
}

export async function markets(request: APIRequestContext): Promise<Market[]> {
  const res = await request.get('/api/markets')
  expect(res.ok()).toBeTruthy()
  return res.json()
}

/**
 * Markets are shared by every test and every run against the same stack. Tests that settle a
 * market take one nobody else uses; the others only move prices relative to what is there.
 */
export async function openMarket(request: APIRequestContext, preferred: string[]): Promise<Market> {
  const all = await markets(request)
  const m = preferred.map((id) => all.find((x) => x.id === id)).find((x) => x?.status === 'OPEN')
  if (!m) throw new Error(`None of ${preferred.join(', ')} is open; restart the stack with a fresh volume`)
  return m
}

export async function currentPrice(request: APIRequestContext, selectionId: string): Promise<number> {
  for (const m of await markets(request)) {
    const s = m.selections.find((x) => x.id === selectionId)
    if (s) return s.price
  }
  throw new Error(`unknown selection ${selectionId}`)
}

export async function setPrice(request: APIRequestContext, selectionId: string, price: number) {
  const res = await request.put(`/api/admin/selections/${selectionId}/price`, { data: { price } })
  expect(res.ok(), await res.text()).toBeTruthy()
}

export const round2 = (n: number) => Math.round(n * 100) / 100
export const money = (n: number) => n.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
