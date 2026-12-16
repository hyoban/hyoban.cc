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
  spreadExpenses,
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
    {
      amount: 3650,
      at: '2026-04-05T10:00:00+08:00',
      category: 'insurance',
      spread: { from: '2026-04-10', to: '2027-04-09' },
    },
  ])
})

describe('spreadExpenses', () => {
  const fen = (expenses: VehicleExpense[]) =>
    expenses.reduce((total, expense) => total + getExpenseFen(expense), 0)
  const inYear = (expenses: VehicleExpense[], year: number) =>
    expenses.filter((expense) => expense.at.startsWith(`${year}-`))

  test('counts an expense evenly on the days it is for, adding up to the fen', () => {
    const premium = line('2025-11-20T10:00+08:00', 1000, 'insurance', {
      refunded: 100,
      spread: { from: '2025-12-01', to: '2026-11-30' },
    })
    const days = spreadExpenses([premium], '2027-01-01')

    expect(days).toHaveLength(365)
    expect(days[0]).toEqual({ amount: 2.46, at: '2025-12-01', category: 'insurance' })
    expect(days.at(-1)!.at).toBe('2026-11-30')
    expect(fen(days)).toBe(90_000)
    expect(fen(inYear(days, 2025)) + fen(inYear(days, 2026))).toBe(90_000)
  })

  test('counts no day after today', () => {
    const premium = line('2026-01-01T10:00+08:00', 365, 'insurance', {
      spread: { from: '2026-01-01', to: '2026-12-31' },
    })

    expect(fen(spreadExpenses([premium], '2026-01-10'))).toBe(1000)
    expect(spreadExpenses([premium], '2025-12-31')).toEqual([])
  })

  test('spreads one with no last day whole over the days up to today', () => {
    const car = line('2025-12-30T10:00+08:00', 400, 'purchase', { spread: { from: '2025-12-31' } })

    expect(inYear(spreadExpenses([car], '2026-01-03'), 2025)).toEqual([
      { amount: 100, at: '2025-12-31', category: 'purchase' },
    ])
    expect(fen(spreadExpenses([car], '2026-01-07'))).toBe(40_000)
    expect(spreadExpenses([car], '2025-12-30')).toEqual([])
  })

  test('leaves the rest whole on the day they were paid', () => {
    const toll = line('2026-05-01T00:10+08:00', 13.5, 'toll', { refunded: 1 })

    expect(spreadExpenses([toll], '2026-05-01')).toEqual([toll])
  })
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
