import assert from 'node:assert/strict'
import { test } from 'vite-plus/test'

import { buildTrip, getMetroLegKey, routeMetro } from '../src/index.ts'

// A made-up network: line 1 runs west to east along latitude 31, line 2 south to north along
// longitude 120.2, crossing it at Cross; a second running of line 2 branches off at North.
const network = {
  lines: [
    {
      city: 'Town',
      ref: '1',
      stops: [
        ['West', 0],
        ['Cross', 2],
        ['East', 4],
      ],
      line: [120, 31, 120.1, 31, 120.2, 31, 120.3, 31.02, 120.4, 31],
    },
    {
      city: 'Town',
      ref: '2',
      stops: [
        ['South', 0],
        ['Cross', 1],
        ['North', 2],
      ],
      line: [120.2, 30.9, 120.2, 31.001, 120.2, 31.1],
    },
    {
      city: 'Town',
      ref: '2',
      stops: [
        ['North', 0],
        ['Branch', 1],
      ],
      line: [120.2, 31.1, 120.3, 31.1],
    },
    {
      city: 'Elsewhere',
      ref: '9',
      stops: [
        ['Cross', 0],
        ['Far', 1],
      ],
      line: [120.2, 31, 121, 31],
    },
  ],
}
const at = (longitude, latitude, name = '') => ({ latitude, longitude, name })

test('a ride on one line follows its track between the two stations, either way', () => {
  const there = routeMetro(network, at(120.001, 31.001), at(120.4, 31.002))

  assert.deepEqual(there.coordinates, [
    [120, 31],
    [120.1, 31],
    [120.2, 31],
    [120.3, 31.02],
    [120.4, 31],
  ])
  assert.ok(there.distance > 38_000 && there.distance < 39_500)

  const back = routeMetro(network, at(120.4, 31), at(120.2, 31))

  assert.deepEqual(back.coordinates, [
    [120.4, 31],
    [120.3, 31.02],
    [120.2, 31],
  ])
})

test('a ride changes lines at a station they share, and between runnings of one line', () => {
  const route = routeMetro(network, at(120, 31), at(120.3, 31.1))

  assert.deepEqual(route.coordinates, [
    [120, 31],
    [120.1, 31],
    [120.2, 31],
    [120.2, 31.001],
    [120.2, 31.1],
    [120.3, 31.1],
  ])
})

test('a place far from every station, or both at one, has no ride', () => {
  assert.equal(routeMetro(network, at(120, 31.5), at(120.4, 31)), undefined)
  assert.equal(routeMetro(network, at(120, 31), at(120.001, 31)), undefined)
})

test('stations of one name in two cities are not one station', () => {
  assert.equal(routeMetro(network, at(120, 31), at(121, 31)), undefined)
})

test('a metro leg is drawn along its cached tracks', () => {
  const west = { ...at(120, 31, 'West'), id: 'west' }
  const east = { ...at(120.4, 31, 'East'), id: 'east' }
  const moment = (id, location, occurredAt, extra = {}) => ({
    dateKey: occurredAt.slice(0, 10),
    id,
    locations: [location],
    occurredAt,
    ...extra,
  })
  const trip = buildTrip(
    { end: '2026-05-01', id: 'town', start: '2026-05-01', title: 'Town' },
    [
      moment('a', west, '2026-05-01T01:00:00Z'),
      moment('b', east, '2026-05-01T02:00:00Z', { reachedBy: 'metro' }),
    ],
    {
      resolveLocation: (id) => (id === 'west' ? west : east),
      routes: { [getMetroLegKey(west, east)]: routeMetro(network, west, east) },
    },
  )

  assert.equal(trip.legs[0].by, 'metro')
  assert.equal(trip.legs[0].route.coordinates.length, 5)
})
