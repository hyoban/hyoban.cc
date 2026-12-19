import assert from 'node:assert/strict'
import { test } from 'vite-plus/test'
import { getDistanceKm, getGreatCircle } from '../src/geo.ts'
import { getRideSummary } from '../src/shape.ts'
import {
  buildTrip,
  defineTrips,
  getLegKey,
  getLooseRides,
  getTrainLegKey,
  isInTrip,
} from '../src/trips.ts'

const hefei = { id: 'hefei', latitude: 31.8206, longitude: 117.2272, name: '合肥' }
const nanjing = { id: 'nanjing', latitude: 32.0603, longitude: 118.7969, name: '南京' }
const rizhao = { id: 'rizhao', latitude: 35.4164, longitude: 119.5269, name: '日照' }
const places = { hefei, nanjing, rizhao }
const resolve = (id) => places[id]

test('rejects invalid, reversed and duplicate trips', () => {
  assert.throws(
    () => defineTrips([{ end: '2026-01-02', id: 'Bad Id', start: '2026-01-01', title: 'x' }]),
    /Invalid trip id/,
  )
  assert.throws(
    () => defineTrips([{ end: '2026-01-01', id: 'reversed', start: '2026-01-02', title: 'x' }]),
    /Invalid date range/,
  )
  assert.throws(
    () =>
      defineTrips([
        { end: '2026-01-01', id: 'same', start: '2026-01-01', title: 'x' },
        { end: '2026-01-02', id: 'same', start: '2026-01-02', title: 'y' },
      ]),
    /Duplicate trip id/,
  )
})

test('keeps located moments inside the inclusive date range', () => {
  const moments = [
    { dateKey: '2026-04-30', id: 'before', locations: [hefei], occurredAt: '2026-04-30' },
    { dateKey: '2026-05-01', id: 'start', locations: [hefei], occurredAt: '2026-05-01' },
    { dateKey: '2026-05-02', id: 'unlocated', locations: [], occurredAt: '2026-05-02' },
    { dateKey: '2026-05-03', id: 'end', locations: [nanjing], occurredAt: '2026-05-03' },
    { dateKey: '2026-05-04', id: 'after', locations: [nanjing], occurredAt: '2026-05-04' },
  ]
  const trip = buildTrip(
    { end: '2026-05-03', id: 'trip', start: '2026-05-01', title: 'Trip' },
    moments,
    { resolveLocation: resolve },
  )

  assert.deepEqual(
    trip.stops.map((stop) => stop.id),
    ['start', 'end'],
  )
  assert.equal(trip.dayCount, 3)
  assert.equal(trip.placeCount, 2)
  assert.equal(trip.drivingKm, Math.round(getDistanceKm(hefei, nanjing)))
})

test('routes through every place of a Moment with several places', () => {
  const trip = buildTrip(
    { end: '2026-05-01', id: 'trip', start: '2026-05-01', title: 'Trip' },
    [
      { dateKey: '2026-05-01', id: 'both', locations: [hefei, nanjing], occurredAt: '2026-05-01' },
      { dateKey: '2026-05-01', id: 'back', locations: [hefei], occurredAt: '2026-05-01' },
    ],
    { resolveLocation: resolve },
  )

  assert.equal(trip.placeCount, 2)
  assert.equal(trip.drivingKm, Math.round(getDistanceKm(hefei, nanjing) * 2))
})

test('threads waypoints between stops by time', () => {
  const trip = buildTrip(
    {
      end: '2026-10-01',
      id: 'trip',
      start: '2026-09-30',
      title: 'Trip',
      waypoints: [
        { at: '2026-09-30T18:00:00+08:00', location: 'hefei' },
        { location: 'nanjing' },
        { at: '2026-10-01T20:00:00+08:00', location: 'hefei' },
      ],
    },
    [
      {
        dateKey: '2026-10-01',
        id: 'rizhao',
        locations: [rizhao],
        occurredAt: '2026-10-01T09:00:00+08:00',
      },
    ],
    { resolveLocation: resolve },
  )

  assert.deepEqual(
    trip.stops.map((stop) => [stop.id, stop.waypoints.map((waypoint) => waypoint.location.id)]),
    [['rizhao', ['hefei', 'nanjing']]],
  )
  assert.deepEqual(
    trip.trailingWaypoints.map((waypoint) => waypoint.location.id),
    ['hefei'],
  )
  assert.deepEqual(
    trip.stops[0].waypoints.map((waypoint) => waypoint.time),
    ['18:00', undefined],
  )
  assert.equal(trip.placeCount, 3)
  assert.equal(
    trip.drivingKm,
    Math.round(
      getDistanceKm(hefei, nanjing) + getDistanceKm(nanjing, rizhao) + getDistanceKm(rizhao, hefei),
    ),
  )
})

test('rejects untimed first waypoints and waypoints out of order or range', () => {
  const trip = (waypoints) => [
    { end: '2026-10-02', id: 'trip', start: '2026-10-01', title: 'Trip', waypoints },
  ]

  assert.throws(() => defineTrips(trip([{ location: 'hefei' }])), /needs an "at" time/)
  assert.throws(
    () => defineTrips(trip([{ at: '2026-09-30', location: 'hefei' }])),
    /Invalid waypoint time/,
  )
  assert.throws(
    () =>
      defineTrips(
        trip([
          { at: '2026-10-02', location: 'hefei' },
          { at: '2026-10-01T08:00:00+08:00', location: 'nanjing' },
        ]),
      ),
    /must be in time order/,
  )
})

test('uses cached road routes except on straight legs', () => {
  const moments = [
    { dateKey: '2026-05-01', id: 'hefei', locations: [hefei], occurredAt: '2026-05-01' },
    { dateKey: '2026-05-01', id: 'nanjing', locations: [nanjing], occurredAt: '2026-05-01' },
    { dateKey: '2026-05-02', id: 'rizhao', locations: [rizhao], occurredAt: '2026-05-02' },
  ]
  const route = {
    coordinates: [
      [117.5, 31.9],
      [118.5, 32],
    ],
    distance: 180_000,
    duration: 7200,
  }
  const trip = buildTrip(
    {
      end: '2026-05-02',
      id: 'trip',
      start: '2026-05-01',
      straightLegs: [['rizhao', 'nanjing', 'ferry']],
      title: 'Trip',
    },
    moments,
    {
      resolveLocation: resolve,
      routes: {
        [getLegKey(hefei, nanjing)]: route,
        [getLegKey(nanjing, rizhao)]: route,
      },
    },
  )

  assert.deepEqual(
    trip.legs.map((leg) => [leg.from.id, leg.to.id, leg.by, leg.route === route]),
    [
      ['hefei', 'nanjing', 'car', true],
      ['nanjing', 'rizhao', 'ferry', false],
    ],
  )
  assert.equal(trip.drivingKm, 180)
  // The straight leg reuses no route, so only the drive to Nanjing counts.
  assert.equal(trip.drivingHours, 2)
})

test('counts no driving for a trip taken only by train', () => {
  const moments = [
    { dateKey: '2026-05-01', id: 'hefei', locations: [hefei], occurredAt: '2026-05-01T09:00' },
    { dateKey: '2026-05-01', id: 'nanjing', locations: [nanjing], occurredAt: '2026-05-01T12:00' },
  ]
  const trip = buildTrip(
    {
      end: '2026-05-01',
      id: 'trip',
      start: '2026-05-01',
      straightLegs: [['nanjing', 'hefei', 'train']],
      title: 'Trip',
    },
    moments,
    { resolveLocation: resolve },
  )

  assert.deepEqual(
    trip.legs.map((leg) => leg.by),
    ['train'],
  )
  assert.equal(trip.drivingKm, 0)
  assert.throws(
    () =>
      defineTrips([
        {
          end: '2026-05-01',
          id: 'bus',
          start: '2026-05-01',
          straightLegs: [['hefei', 'nanjing', 'car']],
          title: 'x',
        },
      ]),
    /Invalid straight leg/,
  )
})

test("takes the way a record says it was reached over the trip's note", () => {
  const moments = [
    { dateKey: '2026-05-01', id: 'hefei', locations: [hefei], occurredAt: '2026-05-01T09:00' },
    {
      dateKey: '2026-05-01',
      id: 'nanjing',
      locations: [nanjing],
      occurredAt: '2026-05-01T12:00',
      reachedBy: 'bus',
    },
    { dateKey: '2026-05-02', id: 'rizhao', locations: [rizhao], occurredAt: '2026-05-02T12:00' },
  ]
  const route = { coordinates: [[118, 32]], distance: 180_000, duration: 7200 }
  const trip = buildTrip(
    {
      end: '2026-05-02',
      id: 'trip',
      start: '2026-05-01',
      straightLegs: [['hefei', 'nanjing', 'train']],
      title: 'Trip',
      waypoints: [{ at: '2026-05-02T08:00', by: 'metro', location: 'hefei' }],
    },
    moments,
    { resolveLocation: resolve, routes: { [getLegKey(hefei, nanjing)]: route } },
  )

  assert.deepEqual(
    trip.legs.map((leg) => [leg.from.id, leg.to.id, leg.by, leg.route === route]),
    [
      ['hefei', 'nanjing', 'bus', true],
      ['nanjing', 'hefei', 'metro', false],
      ['hefei', 'rizhao', 'car', false],
    ],
  )
  // A bus follows the roads but isn't driving.
  assert.equal(trip.drivingKm, Math.round(getDistanceKm(hefei, rizhao)))
})

test('drives back the same way along the outbound route, reversed', () => {
  const moments = [
    { dateKey: '2026-05-01', id: 'hefei', locations: [hefei], occurredAt: '2026-05-01T09:00' },
    { dateKey: '2026-05-01', id: 'nanjing', locations: [nanjing], occurredAt: '2026-05-01T12:00' },
    { dateKey: '2026-05-01', id: 'back', locations: [hefei], occurredAt: '2026-05-01T18:00' },
  ]
  const route = {
    coordinates: [
      [117.2, 31.8],
      [118, 32.1],
      [118.8, 32.06],
    ],
    distance: 180_000,
    duration: 7200,
  }
  const trip = buildTrip(
    {
      end: '2026-05-01',
      id: 'trip',
      sameWayBack: [['hefei', 'nanjing']],
      start: '2026-05-01',
      title: 'Trip',
    },
    moments,
    { resolveLocation: resolve, routes: { [getLegKey(hefei, nanjing)]: route } },
  )
  const [there, back] = trip.legs

  assert.equal(there.route, route)
  assert.equal(there.retraced, undefined)
  assert.equal(back.retraced, true)
  assert.deepEqual(back.route.coordinates, [...route.coordinates].reverse())
  assert.equal(trip.drivingKm, 360)
  assert.throws(
    () =>
      defineTrips([
        { end: '2026-01-01', id: 'x', sameWayBack: [['a', 'a']], start: '2026-01-01', title: 'x' },
      ]),
    /Invalid same-way-back/,
  )
})

test('measures great-circle distance in kilometres', () => {
  const distance = getDistanceKm(hefei, nanjing)

  assert.ok(distance > 140 && distance < 160, `unexpected distance ${distance}`)
  assert.equal(getDistanceKm(hefei, hefei), 0)
})

test('a trip known to the minute leaves out what came before it began and after it ended', () => {
  const trip = {
    start: '2026-04-02',
    end: '2026-04-07',
    startAt: '2026-04-02T08:30:00+08:00',
    endAt: '2026-04-07T21:10:00+08:00',
  }

  assert.equal(isInTrip(trip, '2026-04-02T07:00:00+08:00'), false)
  assert.equal(isInTrip(trip, '2026-04-02T09:00:00+08:00'), true)
  assert.equal(isInTrip(trip, '2026-04-04'), true)
  assert.equal(isInTrip(trip, '2026-04-07T21:30:00+08:00'), false)
  assert.equal(isInTrip(trip, '2026-04-08T08:00:00+08:00'), false)
  assert.equal(
    isInTrip({ start: '2026-04-02', end: '2026-04-07' }, '2026-04-02T00:10:00+08:00'),
    true,
  )
})

test('flies a plane leg along its great circle', () => {
  const tokyo = { id: 'tokyo', latitude: 35.55, longitude: 139.78, name: '东京' }
  const seattle = { id: 'seattle', latitude: 47.45, longitude: -122.31, name: '西雅图' }
  const arc = getGreatCircle(tokyo, seattle)

  assert.deepEqual(arc[0], [139.78, 35.55])
  // Over the Pacific without wrapping, and north of both ends.
  assert.deepEqual(arc.at(-1), [237.69, 47.45])
  assert.ok(arc.every(([longitude], index) => index === 0 || longitude > arc[index - 1][0]))
  assert.ok(Math.max(...arc.map(([, latitude]) => latitude)) > 50)
  // A short hop can't be told from a straight line.
  assert.deepEqual(getGreatCircle([117, 31], [117.5, 31.2]), [
    [117, 31],
    [117.5, 31.2],
  ])

  const trip = buildTrip(
    { end: '2026-05-01', id: 'trip', start: '2026-05-01', title: 'Trip' },
    [
      { dateKey: '2026-05-01', id: 'a', locations: [hefei], occurredAt: '2026-05-01T09:00' },
      {
        dateKey: '2026-05-01',
        id: 'b',
        locations: [rizhao],
        occurredAt: '2026-05-01T12:00',
        reachedBy: 'plane',
      },
    ],
    { resolveLocation: resolve },
  )

  assert.deepEqual(trip.legs[0].route.coordinates, getGreatCircle(hefei, rizhao))
  assert.equal(trip.drivingKm, 0)
})

test('draws what was recorded on board along the ride, not bending the line to it', () => {
  const moments = [
    { dateKey: '2026-05-01', id: 'a', locations: [hefei], occurredAt: '2026-05-01T09:00:00Z' },
    // Posted in the air, naming a place off the way.
    { dateKey: '2026-05-01', id: 'm', locations: [nanjing], occurredAt: '2026-05-01T10:30:00Z' },
    {
      dateKey: '2026-05-01',
      id: 'b',
      locations: [rizhao],
      occurredAt: '2026-05-01T12:30:00Z',
      reachedBy: 'plane',
      ride: { departs: '2026-05-01T10:00:00Z', arrives: '2026-05-01T12:00:00Z' },
    },
  ]
  const trip = buildTrip(
    { end: '2026-05-01', id: 'trip', start: '2026-05-01', title: 'Trip' },
    moments,
    {
      resolveLocation: resolve,
    },
  )
  const arc = getGreatCircle(hefei, rizhao)
  const [longitude, latitude] = [trip.path[1].longitude, trip.path[1].latitude]

  assert.equal(trip.path[1].id, 'nanjing')
  assert.ok(Math.abs(latitude - nanjing.latitude) > 0.3, 'not where it names')
  // A quarter of the way, along the arc.
  const after = arc.findIndex(([x]) => x > longitude)
  const [[x0, y0], [x1, y1]] = [arc[after - 1], arc[after]]
  assert.ok(Math.abs(y0 + ((y1 - y0) * (longitude - x0)) / (x1 - x0) - latitude) < 1e-6)
  assert.ok(after > 1 && after < 5)
  assert.deepEqual(
    trip.legs.map((leg) => [leg.by, leg.ride?.from.id, leg.ride?.to.id]),
    [
      ['plane', 'hefei', 'rizhao'],
      ['plane', 'hefei', 'rizhao'],
    ],
  )
  assert.deepEqual(trip.legs[0].route.coordinates.at(-1), trip.legs[1].route.coordinates[0])

  // Without the ride's times nothing can say it was on board.
  const { ride: _ride, ...untimed } = moments[2]
  const plain = buildTrip(
    { end: '2026-05-01', id: 'trip', start: '2026-05-01', title: 'Trip' },
    [moments[0], moments[1], untimed],
    { resolveLocation: resolve },
  )

  assert.deepEqual(plain.path[1], nanjing)
  assert.deepEqual(
    plain.legs.map((leg) => leg.by),
    ['car', 'plane'],
  )
})

test('a train that called on the way is routed through its stations, keyed by them', () => {
  const via = [{ latitude: 31.3498, longitude: 118.386, name: '芜湖' }]
  const key = getTrainLegKey(hefei, nanjing, via)
  const line = [
    [117.23, 31.82],
    [118.386, 31.3498],
    [118.79, 32.06],
  ]

  assert.equal(key, 'train:117.22720,31.82060;118.38600,31.34980;118.79690,32.06030')
  assert.equal(getTrainLegKey(hefei, nanjing), `train:${getLegKey(hefei, nanjing)}`)

  const trip = buildTrip(
    { end: '2026-05-01', id: 'trip', start: '2026-05-01', title: 'Trip' },
    [
      { dateKey: '2026-05-01', id: 'a', locations: [hefei], occurredAt: '2026-05-01T09:00:00Z' },
      {
        dateKey: '2026-05-01',
        id: 'b',
        locations: [nanjing],
        occurredAt: '2026-05-01T11:00:00Z',
        reachedBy: 'train',
        ride: { departs: '2026-05-01T10:00:00Z', arrives: '2026-05-01T11:00:00Z', via },
      },
    ],
    { resolveLocation: resolve, routes: { [key]: { coordinates: line, distance: 1000 } } },
  )

  assert.deepEqual(trip.legs[0].via, via)
  assert.deepEqual(trip.legs[0].route.coordinates, line)
})

test('draws a ride no trip holds from the record before it, over what was on board', () => {
  const record = (uid, place, occurredAt, extra = {}) => ({
    dateKey: occurredAt.slice(0, 10),
    locations: [place],
    occurredAt,
    uid,
    ...extra,
  })
  const records = [
    record('A', hefei, '2026-05-01T08:00:00Z'),
    // Driven: not a ride.
    record('B', nanjing, '2026-05-01T09:00:00Z', { reachedBy: 'car' }),
    record('C', hefei, '2026-05-01T10:30:00Z'),
    record('D', rizhao, '2026-05-01T12:30:00Z', {
      reachedBy: 'plane',
      ride: { arrives: '2026-05-01T12:00:00Z', departs: '2026-05-01T10:00:00Z' },
    }),
    // In a trip with the record before it: the trip draws it.
    record('E', nanjing, '2026-05-03T09:00:00Z', { reachedBy: 'train' }),
    record('F', hefei, '2026-05-03T12:00:00Z', { reachedBy: 'train' }),
  ]
  const trips = [{ end: '2026-05-03', start: '2026-05-03' }]
  const rides = getLooseRides(records, trips)

  // D left from B, C posted on board; E's leg from D starts outside the trip, so it's loose too.
  assert.deepEqual(
    rides.map(({ definition, records }) => [definition.id, records.map(({ uid }) => uid)]),
    [
      ['ride-d', ['B', 'C', 'D']],
      ['ride-e', ['D', 'E']],
    ],
  )
  assert.equal(rides[1].records[0].reachedBy, undefined)

  const built = buildTrip(rides[0].definition, rides[0].records, { resolveLocation: resolve })
  const summary = getRideSummary(built)

  assert.deepEqual(
    built.legs.map((leg) => leg.by),
    ['plane', 'plane'],
  )
  assert.deepEqual(
    summary.segments.map((segment) => segment.straight),
    [true, true],
  )
  assert.deepEqual([summary.start, summary.end], ['2026-05-01', '2026-05-01'])
})
