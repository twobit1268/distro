import { expect, test } from '@playwright/test'
import { freshUser, money, openAs, openMarket } from './helpers'

test('settling a market pays the winner and updates the wallet live', async ({ page, request }) => {
  const user = freshUser()
  // Settling is permanent, so this test owns markets no other test touches.
  const market = await openMarket(request, ['m-3001', 'm-3002', 'm-2001'])
  const [winner, loser] = market.selections

  await openAs(page, user)

  // Two bets: one on each side.
  for (const [sel, stake] of [[winner, 20], [loser, 10]] as const) {
    await page.getByTestId(`price-${sel.id}`).click()
    await page.getByTestId('stake-input').fill(String(stake))
    await page.getByTestId('place-bet').click()
    await expect(page.getByTestId('bet-history').locator('li').first().getByTestId('bet-status')).toHaveText('ACCEPTED')
  }
  await expect(page.getByTestId('wallet-balance')).toContainText('970.00')

  const bets = await (await request.get(`/api/bets?userId=${user}`)).json()
  const winning = bets.find((b: { selectionId: string }) => b.selectionId === winner.id)

  // Settle through the UI's trader console.
  await page.getByTestId('admin-toggle').click()
  await page.getByTestId(`winner-select-${market.id}`).selectOption(winner.id)
  await page.getByTestId(`settle-${market.id}`).click()

  await expect(page.getByTestId(`market-${market.id}`).getByTestId('market-settled')).toBeVisible()
  await expect(page.getByTestId(`bet-${winning.id}`).getByTestId('bet-status')).toHaveText('WON')
  await expect(page.getByTestId('bet-history').locator('li[data-status="LOST"]')).toHaveCount(1)

  const expected = 970 + winning.potentialPayout
  await expect(page.getByTestId('wallet-balance')).toContainText(money(expected))

  // The ledger agrees with the balance: grant, two stakes, one payout.
  const ledger = await (await request.get(`/api/wallet/ledger?userId=${user}`)).json()
  expect(ledger.map((e: { type: string }) => e.type).sort()).toEqual(['INITIAL_GRANT', 'PAYOUT', 'STAKE', 'STAKE'])
})
