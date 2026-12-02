import { fileURLToPath } from 'node:url'
import type { VehicleCharge } from '@hyoban/data-spec'
import { describe, expect, test } from 'vite-plus/test'
import {
  TRIP_CATEGORIES,
  getChargePrice,
  getCostBreakdown,
  getExpenseFen,
  getExpensesBetween,
  pairChargePayments,
  readVehicleExpenses,
  type VehicleExpense,
} from './vehicle-costs.ts'

const fixtures = fileURLToPath(
  new URL('../../../../packages/data-spec/test/fixtures/data', import.meta.url),
)

const line = (
  at: string,
  amount: number,
  category: VehicleExpense['category'],
  extra: Partial<VehicleExpense> = {},
): VehicleExpense => ({ amount, at, category, ...extra })

const fastCharge = (at: string, amount: number) =>
  line(at, amount, 'charging', { subcategory: '快充' })

const charge = (startedAt: string, energyWh: number, minutes = 30): VehicleCharge => ({
  durationSeconds: minutes * 60,
  energyWh,
  source: { captureId: '0'.repeat(64), method: 'screen', pointer: '/' },
  startedAt,
  type: 'DC',
})

test('the car’s costs are the public bills in its categories, oldest first', () => {
  expect(readVehicleExpenses(fixtures)).toEqual([
    { amount: 13.5, at: '2026-04-04T21:10:00+08:00', category: 'toll' },
    {
      amount: 42.8,
      at: '2026-04-05T08:20:00+08:00',
      category: 'charging',
      refunded: 2.8,
      subcategory: '快充',
    },
  ])
})

test('an expense costs what was paid less what came back, in exact fen', () => {
  expect(
    getExpenseFen(line('2026-07-19T19:03+08:00', 5239.42, 'insurance', { refunded: 675 })),
  ).toBe(456_442)
})

test('breaks costs down by category, leaving out what came back in full', () => {
  const costs = getCostBreakdown(
    [
      line('2026-01-01T10:00+08:00', 0.1, 'toll'),
      line('2026-01-01T11:00+08:00', 0.2, 'toll'),
      line('2026-01-01T12:00+08:00', 20, 'parking'),
      line('2026-01-01T13:00+08:00', 288, 'accessories', { refunded: 288 }),
      line('2026-01-01T14:00+08:00', 99, 'fine'),
    ],
    [...TRIP_CATEGORIES, 'accessories'],
  )

  expect(costs).toEqual({
    categories: [
      { category: 'parking', fen: 2000 },
      { category: 'toll', fen: 30 },
    ],
    total: 2030,
  })
})

test('picks the lines of a stretch of days, both ends included', () => {
  const expenses = [
    line('2026-05-01T00:10+08:00', 1, 'toll'),
    line('2026-05-03T23:59+08:00', 2, 'toll'),
    line('2026-05-04T00:00+08:00', 3, 'toll'),
  ]

  expect(getExpensesBetween(expenses, '2026-05-01', '2026-05-03')).toHaveLength(2)
})

describe('pairChargePayments', () => {
  test('pairs a fast charge with one payment around it, never a slow one', () => {
    const pairs = pairChargePayments(
      [
        charge('2026-06-19T10:00+08:00', 40_000),
        charge('2026-06-19T15:00+08:00', 10_000),
        { ...charge('2026-06-19T20:00+08:00', 30_000), type: 'AC' },
      ],
      [
        fastCharge('2026-06-19T10:40+08:00', 36),
        line('2026-06-19T20:30+08:00', 20, 'charging', { subcategory: '家充' }),
        fastCharge('2026-06-20T10:40+08:00', 15),
      ],
    )

    expect(pairs).toHaveLength(1)
    expect(getChargePrice(pairs)).toEqual({
      count: 1,
      energyWh: 40_000,
      fen: 3600,
      yuanPerKwh: 0.9,
    })
  })

  test('leaves a session paid some other way without the next one’s payment', () => {
    // Paid with points at 09:42, so its window reaches the 12:56 payment for the next one.
    const morning = charge('2026-06-19T09:42+08:00', 31_100, 17)
    const noon = charge('2026-06-19T12:07+08:00', 23_800, 42)
    const pairs = pairChargePayments([morning, noon], [fastCharge('2026-06-19T12:56+08:00', 25.13)])

    expect(pairs.map(({ charge }) => charge)).toEqual([noon])
  })

  test('returns the pairs oldest first', () => {
    const first = charge('2026-06-19T09:00+08:00', 10_000)
    const second = charge('2026-06-19T09:20+08:00', 10_000)
    const pairs = pairChargePayments(
      [first, second],
      [fastCharge('2026-06-19T09:31+08:00', 9), fastCharge('2026-06-19T09:51+08:00', 9)],
    )

    expect(pairs.map(({ charge }) => charge)).toEqual([first, second])
  })

  test('has no price without energy', () => {
    expect(getChargePrice([]).yuanPerKwh).toBeUndefined()
  })
})
