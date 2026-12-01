import { expect, test } from '@playwright/test'
import { currentPrice, freshUser, openAs, round2, setPrice } from './helpers'

test('odds lengthen while the slip is open: user sees it, bet is struck at the better price', async ({ page, request }) => {
  await openAs(page, freshUser())
  const sel = 's-1002-away'
  const quoted = await currentPrice(request, sel)

  await page.getByTestId(`price-${sel}`).click()
  await expect(page.getByTestId('slip-price')).toContainText(quoted.toFixed(2))

  const better = round2(quoted + 0.5)
  await setPrice(request, sel, better)

  const banner = page.getByTestId('odds-moved-banner')
  await expect(banner).toContainText(`${quoted.toFixed(2)} → ${better.toFixed(2)}`)
  await expect(banner).toContainText('your setting accepts this')

  // Policy "accept higher odds" (the default): place without accepting; the server re-validates
  // against the new price and accepts at it.
  await page.getByTestId('place-bet').click()
  const bet = page.getByTestId('bet-history').locator('li').first()
  await expect(bet.getByTestId('bet-status')).toHaveText('ACCEPTED')
  await expect(bet).toContainText(`@ ${better.toFixed(2)}`)
  await expect(bet.getByTestId('bet-price-moved')).toContainText(`asked ${quoted.toFixed(2)}`)
})

test('odds shorten after the page last heard about them: server rejects, user re-confirms', async ({ page, request }) => {
  // Cut the live stream so this browser keeps showing the old price: the "stale client" case
  // that server-side re-validation exists for.
  await page.route('**/api/stream**', (route) => route.abort())
  const user = freshUser()
  await page.goto(`/?user=${user}`)
  // With the stream blocked, the page still has data: it loads its snapshot over REST.
  await expect(page.getByTestId('wallet-balance')).toContainText('1,000.00')
  await expect(page.getByTestId('connection-status')).not.toHaveText('live')

  const sel = 's-1002-home'
  const quoted = await currentPrice(request, sel)
  await page.getByTestId(`price-${sel}`).click()
  await expect(page.getByTestId('slip-price')).toContainText(quoted.toFixed(2))
  await page.getByTestId('policy-select').selectOption('HIGHER')

  const worse = round2(Math.max(1.05, quoted - 0.25))
  await setPrice(request, sel, worse)
  await expect(page.getByTestId('odds-moved-banner')).toHaveCount(0) // the page does not know

  await page.getByTestId('place-bet').click()

  const dialog = page.getByTestId('price-changed-dialog')
  await expect(dialog).toContainText(`${quoted.toFixed(2)} → ${worse.toFixed(2)}`)
  await expect(dialog).toContainText('Nothing was charged')
  const betsBefore = await (await request.get(`/api/bets?userId=${user}`)).json()
  expect(betsBefore).toHaveLength(0)

  await page.getByTestId('accept-and-place').click()
  await expect.poll(async () => {
    const bets = await (await request.get(`/api/bets?userId=${user}`)).json()
    return bets[0]?.status
  }).toBe('ACCEPTED')
  const [bet] = await (await request.get(`/api/bets?userId=${user}`)).json()
  expect(bet.price).toBe(worse)
})

test('"never accept a change" refuses even a better price', async ({ page, request }) => {
  await page.route('**/api/stream**', (route) => route.abort())
  const user = freshUser()
  const sel = 's-1001-home'
  await page.goto(`/?user=${user}`)
  const quoted = await currentPrice(request, sel)
  await page.getByTestId(`price-${sel}`).click()
  await expect(page.getByTestId('slip-price')).toContainText(quoted.toFixed(2))
  await page.getByTestId('policy-select').selectOption('NONE')
  await setPrice(request, sel, round2(quoted + 0.3))

  await page.getByTestId('place-bet').click()
  await expect(page.getByTestId('price-changed-dialog')).toBeVisible()
})
