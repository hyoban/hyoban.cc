import { expect, test } from 'vite-plus/test'
import { isSnowSeason } from './snow'

test('snows from December to the end of February', () => {
  expect(isSnowSeason(new Date(2026, 10, 30, 23, 59))).toBe(false)
  expect(isSnowSeason(new Date(2026, 11, 1))).toBe(true)
  expect(isSnowSeason(new Date(2027, 0, 15))).toBe(true)
  expect(isSnowSeason(new Date(2028, 1, 29, 23, 59))).toBe(true)
  expect(isSnowSeason(new Date(2027, 2, 1))).toBe(false)
})
