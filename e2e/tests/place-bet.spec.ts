import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { freshUser, openAs } from './helpers'

test('placing a bet: pending, then accepted once the wallet reserves the stake', async ({ page }) => {
  const user = freshUser()
  await openAs(page, user)

  await page.getByTestId('price-s-1001-draw').click()
  await expect(page.getByTestId('slip-selection')).toHaveText('Draw')
  await page.getByTestId('stake-input').fill('25')
  await page.getByTestId('place-bet').click()

  const bet = page.getByTestId('bet-history').locator('li').first()
  await expect(bet.getByTestId('bet-status')).toHaveText('ACCEPTED')
  await expect(page.getByTestId('wallet-balance')).toContainText('975.00')
  await expect(page.getByTestId('bet-slip')).toContainText('Pick a price')
})

test('a stake above the remaining balance is rejected by the wallet and costs nothing', async ({ page }) => {
  await openAs(page, freshUser())

  // 600 + 600 > 1000: the first is reserved, the second must be refused by the wallet.
  for (const expected of ['ACCEPTED', 'REJECTED']) {
    await page.getByTestId('price-s-1001-away').click()
    await page.getByTestId('stake-input').fill('600')
    await page.getByTestId('place-bet').click()
    await expect(page.getByTestId('bet-history').locator('li').first().getByTestId('bet-status')).toHaveText(expected)
  }
  await expect(page.getByTestId('bet-history').locator('li').first()).toContainText('INSUFFICIENT_FUNDS')
  await expect(page.getByTestId('wallet-balance')).toContainText('400.00')
})

test('a stake over the per-bet limit is refused up front with a message', async ({ page }) => {
  await openAs(page, freshUser())
  await page.getByTestId('price-s-1001-away').click()
  await page.getByTestId('stake-input').fill('1000.50')
  await page.getByTestId('place-bet').click()
  await expect(page.getByTestId('slip-error')).toBeVisible()
  await expect(page.getByTestId('bet-history').locator('li')).toHaveCount(0)
  await expect(page.getByTestId('wallet-balance')).toContainText('1,000.00')
})

test('the same Idempotency-Key sent twice places one bet and charges once', async ({ request }) => {
  const user = freshUser()
  const key = randomUUID()
  const markets = await (await request.get('/api/markets')).json()
  const sel = markets[0].selections[0]
  const body = { selectionId: sel.id, stake: 10, quotedPrice: sel.price, acceptPriceChange: 'ANY' }

  const first = await request.post(`/api/bets?userId=${user}`, { headers: { 'Idempotency-Key': key }, data: body })
  const retry = await request.post(`/api/bets?userId=${user}`, { headers: { 'Idempotency-Key': key }, data: body })

  expect(first.status()).toBe(202)
  expect(retry.status()).toBe(200)
  expect((await retry.json()).id).toBe((await first.json()).id)

  await expect.poll(async () => (await (await request.get(`/api/wallet?userId=${user}`)).json()).balance).toBe(990)
  const bets = await (await request.get(`/api/bets?userId=${user}`)).json()
  expect(bets).toHaveLength(1)
})
