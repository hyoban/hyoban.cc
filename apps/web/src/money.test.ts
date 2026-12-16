import { expect, test } from 'vite-plus/test'
import { formatCarSum } from './car-model.ts'
import { formatFen } from './data/vehicle-costs.ts'
import { formatYuan } from './money.ts'
import { formatBillAmount } from './moments/bills.ts'

test('an amount is written to the cent, a whole one without a point', () => {
  expect(formatYuan(1102)).toBe('¥1,102')
  expect(formatYuan(12.5)).toBe('¥12.50')
  expect(formatYuan(177.4 / 5)).toBe('¥35.48')
  expect(formatFen(110234)).toBe('¥1,102.34')
  expect(formatCarSum({ meters: 0, wh: 0, fen: 1250, driven: 0 }).spent).toBe('花费 ¥12.50')
  expect(formatBillAmount(12.5, 'CNY')).toBe('¥12.50')
  expect(formatBillAmount(1200, 'JPY')).toBe('JP¥1,200')
})
