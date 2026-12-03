import { expect, test } from 'vite-plus/test'
import { rideLine } from './ride.ts'

test('a ride reads as the app says it: the way and its number, who runs it and when, how far', () => {
  expect(
    rideLine({
      by: 'plane',
      number: 'XX1',
      operator: 'Example Air',
      departs: '2030-01-05T23:10:00+08:00',
      arrives: '2030-01-06T01:20:00+08:00',
      distanceKm: 1200,
    }),
  ).toEqual({
    icon: 'i-lucide-plane',
    title: '飞机 XX1',
    detail: 'Example Air 23:10–01:20',
    value: '1,200 公里',
  })
  expect(rideLine({ by: 'metro' })).toEqual({
    icon: 'i-lucide-tram-front',
    title: '地铁',
    value: '',
  })
  expect(rideLine({ by: 'bus', number: '7' }).title).toBe('公交 7')
})
