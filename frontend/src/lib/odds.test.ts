import { describe, expect, it } from 'vitest'
import { applyOddsChange, policyAccepts, potentialReturn } from './odds'
import type { Market } from '../types'

const board = (): Market[] => [
  {
    id: 'm-1', name: 'A vs B', sport: 'Football', startsAt: '', status: 'OPEN', winningSelectionId: null,
    selections: [{ id: 's-1', name: 'A', price: 2.0, version: 3 }],
  },
]

describe('applyOddsChange', () => {
  it('applies a newer price and reports the direction', () => {
    const m = board()
    expect(applyOddsChange(m, { marketId: 'm-1', selectionId: 's-1', previousPrice: 2, price: 2.2, version: 4 })).toBe('up')
    expect(m[0].selections[0].price).toBe(2.2)
  })

  it('ignores an event older than the snapshot so the price never rolls back', () => {
    const m = board()
    expect(applyOddsChange(m, { marketId: 'm-1', selectionId: 's-1', previousPrice: null, price: 9.9, version: 3 })).toBeNull()
    expect(m[0].selections[0].price).toBe(2.0)
  })

  it('ignores unknown selections', () => {
    expect(applyOddsChange(board(), { marketId: 'm-9', selectionId: 's-9', previousPrice: null, price: 2, version: 9 })).toBeNull()
  })
})

describe('potentialReturn', () => {
  it.each([
    [10, 2.5, 25],
    [0.33, 3.33, 1.09],
    [7.77, 2.13, 16.55],
    [0, 2, 0],
    [-5, 2, 0],
  ])('stake %s at %s returns %s', (stake, price, expected) => {
    expect(potentialReturn(stake, price)).toBe(expected)
  })
})

describe('policyAccepts mirrors the server', () => {
  it.each([
    ['NONE', 2, 2, true],
    ['NONE', 2, 2.1, false],
    ['HIGHER', 2, 2.1, true],
    ['HIGHER', 2, 1.9, false],
    ['ANY', 2, 1.5, true],
  ] as const)('%s quoted %s now %s -> %s', (policy, quoted, current, expected) => {
    expect(policyAccepts(policy, quoted, current)).toBe(expected)
  })
})
