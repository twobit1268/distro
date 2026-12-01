import { expect, test } from '@playwright/test'
import { currentPrice, freshUser, openAs, round2, setPrice } from './helpers'

test('a price change in odds-service reaches the open page over SSE without a reload', async ({ page, request }) => {
  await openAs(page, freshUser())
  const sel = 's-2002-away'
  const before = await currentPrice(request, sel)
  const after = round2(before + 0.37)

  await setPrice(request, sel, after)

  const button = page.getByTestId(`price-${sel}`)
  await expect(page.getByTestId(`price-value-${sel}`)).toContainText(after.toFixed(2))
  // Flash and arrow show the direction of the move, then fade.
  await expect(button).toHaveClass(/\bup\b/)
  await expect(button).toContainText('▲')
  await expect(button).not.toHaveClass(/\bup\b/, { timeout: 5_000 })
})

test('a lower price flashes down', async ({ page, request }) => {
  await openAs(page, freshUser())
  const sel = 's-2002-home'
  const before = await currentPrice(request, sel)
  await setPrice(request, sel, round2(Math.max(1.05, before - 0.2)))
  await expect(page.getByTestId(`price-${sel}`)).toHaveClass(/\bdown\b/)
})
