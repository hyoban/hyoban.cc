import { fileURLToPath } from 'node:url'
import { expect, test } from 'vite-plus/test'
import { getSpending } from '../moments/bills.ts'
import { readBills } from './store.ts'

const fixtures = fileURLToPath(
  new URL('../../../../packages/data-spec/test/fixtures/data', import.meta.url),
)

test('the site reads the public bills alone, down to their public fields, notes left out', () => {
  expect(readBills(fixtures)).toEqual([
    {
      v: 1,
      visibility: 'public',
      kind: 'expense',
      amount: 86,
      currency: 'CNY',
      category: '餐饮 › 晚餐',
      uid: '01KNC1KQ00WZ3M8E5R7T2Y4B6N',
      at: '2026-04-04T18:50:00+08:00',
      place: 'hangzhou',
    },
    {
      v: 1,
      visibility: 'public',
      kind: 'expense',
      amount: 13.5,
      currency: 'CNY',
      category: '过路费',
      uid: '01KNCB7E00T9MQ2XG4H6J8K0M2',
      at: '2026-04-04T21:10:00+08:00',
    },
    {
      v: 1,
      visibility: 'public',
      kind: 'expense',
      amount: 42.8,
      currency: 'CNY',
      category: '充电 › 快充',
      refunded: 2.8,
      uid: '01KNDX3R00B5N7Q9S1V3X5Z7C9',
      at: '2026-04-05T08:20:00+08:00',
    },
    {
      v: 1,
      visibility: 'public',
      kind: 'expense',
      amount: 20,
      currency: 'CNY',
      category: '交通 › 停车',
      refunded: 5,
      uid: '01KNE2A9C0R4T6V8X0Z2B4D6F8',
      at: '2026-04-05T09:30:00+08:00',
    },
    {
      v: 1,
      visibility: 'public',
      kind: 'expense',
      amount: 3650,
      currency: 'CNY',
      category: '车险',
      spreadFrom: '2026-04-10',
      spreadTo: '2027-04-09',
      uid: '01KNE40G00D2F4H6K8M0P2R4T6',
      at: '2026-04-05T10:00:00+08:00',
    },
  ])
})

test('what the bills spent leaves out what their refunds brought back', () => {
  const bill = {
    currency: 'CNY',
    dateKey: '2026-04-05',
    id: 'a',
    locations: [],
    occurredAt: '2026-04-05',
    uid: 'A',
  }
  expect(
    getSpending([
      { ...bill, amount: 20, kind: 'expense', refunded: 5 },
      { ...bill, amount: 30, kind: 'expense', refunded: 30 },
      { ...bill, amount: 9, kind: 'income' },
    ]),
  ).toEqual([{ amount: 15, count: 2, currency: 'CNY' }])
})
