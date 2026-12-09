import assert from 'node:assert/strict'
import { test } from 'vite-plus/test'

import { handle } from '../src/index.ts'
import { getStableUlid } from '@hyoban/data-spec/entry'
import { getLegKey } from '@hyoban/trip-map'

import {
  buildLooseRides,
  createRouteFetcher,
  decodePolyline,
  fillRoutes,
  FETCHES_PER_RUN,
  getNeededLegs,
} from '../src/routes.ts'
import { call, get, publishMoments, setUp, snapshot, token } from './setup.mjs'

// The trips' routes: worked out from the trips and Moments in the database the way the
// routes script worked them out, fetched when missing, and served as the site draws them.

const owner = { auth: token }
const now = '2026-10-20T00:00:00Z'

function setUpWithData() {
  const setup = setUp()

  setup.importSnapshot()

  return setup
}

/** What `meta` keeps of `GET /v2/routes`, as it answers it. */
function readKept(sqlite) {
  const value = (key) => sqlite.prepare(`SELECT value FROM meta WHERE key = ?`).get(key)?.value

  return {
    revision: Number(value('trip_routes_revision_4')),
    trips: JSON.parse(value('trip_routes')),
  }
}

const refuse = async (leg) => {
  throw new Error(`Nothing should be fetched, but ${leg.from.name} → ${leg.to.name} was`)
}

test('the legs the trips need are the ones the fixture has routes for, so none are fetched or dropped', async () => {
  const { env } = setUpWithData()
  const result = await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, refuse)

  assert.deepEqual(result, { fetched: 0, removed: 0, failed: 0, left: 0 })
})

test('a missing leg is fetched once, a train leg between the places’ stations', async () => {
  const { env, sqlite } = setUpWithData()
  const trainKey = Object.keys(snapshot.routes).find((key) => key.startsWith('train:'))
  const driveKey = Object.keys(snapshot.routes).find((key) => !key.startsWith('train:'))

  sqlite.prepare(`DELETE FROM routes WHERE key IN (?, ?)`).run(trainKey, driveKey)

  const asked = []
  const fetchRoute = async (leg) => {
    asked.push(leg)
    return {
      coordinates: [
        [leg.from.longitude, leg.from.latitude],
        [leg.to.longitude, leg.to.latitude],
      ],
      distance: 1000,
    }
  }
  const result = await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, fetchRoute)

  assert.equal(result.fetched, 2)
  assert.equal(result.removed, 0)

  const train = asked.find((leg) => leg.by === 'train')
  const places = Object.values(snapshot.places)

  // From a station when the place has one, never from a city's centre that has one.
  assert.ok(
    train.from.name.endsWith('站') ||
      !places.some((place) => place.station && place.name === train.from.name),
  )

  const { body } = await get(env, '/v2/export', owner)

  assert.ok(trainKey in body.routes && driveKey in body.routes)
  assert.deepEqual(await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, refuse), {
    fetched: 0,
    removed: 0,
    failed: 0,
    left: 0,
  })
})

test('a ride no trip holds has its leg fetched too, by rail for a train, none for a flight', () => {
  const places = {
    a: { latitude: 30, longitude: 120, name: 'A' },
    b: {
      latitude: 31,
      longitude: 121,
      name: 'B',
      station: { latitude: 31.1, longitude: 121.1, name: 'B 站' },
    },
    c: { latitude: 35, longitude: 125, name: 'C' },
  }
  const record = (uid, place, at, extra = {}) => ({ at, place, uid, ...extra })
  const inputs = {
    places,
    records: [
      record('01A', 'a', '2026-05-01T08:00:00+08:00'),
      record('01B', 'b', '2026-05-01T10:00:00+08:00', { reachedBy: 'train' }),
      record('01C', 'c', '2026-05-01T14:00:00+08:00', { reachedBy: 'plane' }),
      // In the time of a plan: not lived, so not a ride.
      record('01D', 'a', '2026-06-01T08:00:00+08:00', { reachedBy: 'bus' }),
    ],
    trips: [
      {
        end: '2026-06-01',
        id: 'plan',
        planned: true,
        sameWayBack: [],
        start: '2026-06-01',
        straightLegs: [],
        title: 'Plan',
        waypoints: [],
      },
    ],
  }
  const rides = buildLooseRides(inputs)

  assert.deepEqual(
    rides.map((ride) => [ride.id, ride.legs.map((leg) => leg.by)]),
    [
      ['ride-01b', ['train']],
      ['ride-01c', ['plane']],
    ],
  )
  assert.deepEqual(
    [...getNeededLegs(rides, places).values()].map((leg) => [leg.by, leg.from.name, leg.to.name]),
    [['train', 'A', 'B 站']],
  )
})

test('a drive is asked of Valhalla, its shape decoded, and a leg it can never route has none', async () => {
  const leg = {
    by: 'car',
    from: { latitude: 30, longitude: 120, name: 'A' },
    to: { latitude: 30.02, longitude: 120.01, name: 'B' },
  }
  const asked = []
  const answer =
    (body, status = 200) =>
    async (url, init) => {
      asked.push({ url: new URL(url), init })
      return new Response(JSON.stringify(body), { status })
    }
  const route = await createRouteFetcher(
    answer({
      trip: { legs: [{ shape: '_w`fx@__f{cF_af@_pR' }], summary: { length: 2.4567, time: 301.6 } },
    }),
  )(leg)

  assert.deepEqual(decodePolyline('_w`fx@__f{cF_af@_pR'), [
    [120, 30],
    [120.01, 30.02],
  ])
  assert.deepEqual(route, {
    coordinates: [
      [120, 30],
      [120.01, 30.02],
    ],
    distance: 2457,
    duration: 302,
  })
  assert.equal(asked[0].url.host, 'valhalla1.openstreetmap.de')
  assert.equal(JSON.parse(asked[0].url.searchParams.get('json')).costing, 'auto')
  assert.ok(asked[0].init.headers['User-Agent'])

  const none = await createRouteFetcher(
    answer({ error_code: 442, error: 'No path could be found for input' }, 400),
  )(leg)

  assert.equal(none, undefined)
  await assert.rejects(createRouteFetcher(answer({ error_code: 999, error: 'Busy' }, 503))(leg))
})

test('a fill fetches at most a batch, and leaves the rest for the next', async () => {
  const { env, importSnapshot } = setUp()
  const stops = Array.from({ length: FETCHES_PER_RUN + 5 }, (_, index) => `stop-${index}`)
  const long = {
    id: 'long-drive',
    title: '很长的一趟',
    start: '2026-06-01',
    end: '2026-06-02',
    createdAt: now,
    updatedAt: now,
  }
  const moments = stops.map((place, index) => {
    const at = new Date(Date.parse('2026-06-01T00:00:00Z') + index * 3_600_000).toISOString()

    return {
      uid: getStableUlid(at, place),
      occurredAt: at.replace('.000Z', 'Z'),
      places: [place],
      text: place,
      published: { at: now },
      createdAt: now,
      updatedAt: now,
    }
  })

  importSnapshot({
    ...snapshot,
    places: {
      ...snapshot.places,
      ...Object.fromEntries(
        stops.map((id, index) => [
          id,
          { name: `第${index}站`, latitude: 30 + index / 100, longitude: 120 },
        ]),
      ),
    },
    trips: [...snapshot.trips, long],
    moments: [...snapshot.moments, ...moments],
    routes: {},
  })

  let calls = 0
  const result = await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, async () => {
    calls += 1
    return undefined
  })

  assert.equal(calls, FETCHES_PER_RUN)
  assert.equal(
    result.left,
    Object.keys(snapshot.routes).length + stops.length - 1 - FETCHES_PER_RUN,
  )
})

test('?again=drives routes every drive again, keeping each old route until its new one comes', async () => {
  const { env, sqlite } = setUpWithData()
  const drives = Object.keys(snapshot.routes).filter((key) => !key.startsWith('train:'))
  const realFetch = globalThis.fetch
  const asked = []

  // Valhalla finds every drive a road but the first, and the rail demo isn't asked.
  globalThis.fetch = async (url) => {
    const { searchParams } = new URL(new Request(url).url)
    const [from, to] = JSON.parse(searchParams.get('json')).locations
    const key = getLegKey(
      { longitude: from.lon, latitude: from.lat },
      { longitude: to.lon, latitude: to.lat },
    )

    asked.push(key)

    return key === drives[0]
      ? Response.json({ error_code: 442 }, { status: 400 })
      : Response.json({
          trip: { legs: [{ shape: '_w`fx@__f{cF_af@_pR' }], summary: { length: 1, time: 60 } },
        })
  }

  try {
    const { status, body } = await call(env, 'POST', '/v2/routes?again=drives', owner)
    const route = (key) =>
      sqlite.prepare(`SELECT record, deleted_at FROM routes WHERE key = ?`).get(key)

    assert.equal(status, 200)
    assert.equal(body.queued, drives.length)
    assert.deepEqual(new Set(asked), new Set(drives.slice(0, FETCHES_PER_RUN)))
    assert.ok(route(drives[0]).deleted_at, 'a drive with no road now loses its route')
    assert.deepEqual(JSON.parse(route(drives[1]).record).coordinates, [
      [120, 30],
      [120.01, 30.02],
    ])

    // Once all are routed, nothing is left to ask for.
    while ((await call(env, 'POST', '/v2/routes', owner)).body.left > 0);
    asked.length = 0
    assert.deepEqual((await call(env, 'POST', '/v2/routes', owner)).body, {
      fetched: 0,
      removed: 0,
      failed: 0,
      left: 0,
    })
    assert.deepEqual(asked, [])
    assert.equal((await call(env, 'POST', '/v2/routes?again=trains', owner)).status, 400)
  } finally {
    globalThis.fetch = realFetch
  }
})

test('a leg with no route is remembered and not asked for again, and one that failed is', async () => {
  const { env, sqlite } = setUpWithData()
  const [noRoad, failing] = Object.keys(snapshot.routes).filter((key) => !key.startsWith('train:'))

  sqlite.prepare(`DELETE FROM routes WHERE key IN (?, ?)`).run(noRoad, failing)

  const asked = []
  const fetchRoute = async (leg) => {
    const key = getLegKey(leg.from, leg.to)

    asked.push(key)

    if (key === failing) {
      throw new Error('Directions is down')
    }

    return undefined
  }
  const realError = console.error
  const realWarn = console.warn

  console.error = () => {}
  console.warn = () => {}

  try {
    const first = await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, fetchRoute)

    assert.deepEqual(first, { fetched: 0, removed: 0, failed: 1, left: 0 })
    assert.deepEqual(new Set(asked), new Set([noRoad, failing]))

    asked.length = 0

    const second = await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, fetchRoute)

    assert.equal(second.failed, 1)
    assert.deepEqual(asked, [failing], 'only the one that failed is asked for again')
  } finally {
    console.error = realError
    console.warn = realWarn
  }
})

test('a route no trip needs any more is marked deleted', async () => {
  const fresh = setUpWithData()

  fresh.sqlite
    .prepare(
      `INSERT INTO routes (key, rev, record) VALUES ('1.00000,1.00000;2.00000,2.00000', 1, ?)`,
    )
    .run(
      JSON.stringify({
        coordinates: [
          [1, 1],
          [2, 2],
        ],
        distance: 1,
      }),
    )

  const removed = await fillRoutes({ db: fresh.env.DB, bucket: fresh.env.BUCKET, now }, refuse)

  assert.equal(removed.removed, 1)
  assert.ok(
    !('1.00000,1.00000;2.00000,2.00000' in (await get(fresh.env, '/v2/export', owner)).body.routes),
  )
})

test('GET /v2/routes gives every trip with Moments its stretches, drives solid and the rest dashed', async () => {
  const { env } = setUpWithData()
  const { status, body } = await get(env, '/v2/routes')

  assert.equal(status, 200)
  assert.ok(body.revision > 0)

  const trips = Object.entries(body.trips)

  assert.ok(trips.length > 0)

  for (const [, segments] of trips) {
    assert.ok(segments.length > 0)

    for (const segment of segments) {
      assert.equal(typeof segment.straight, 'boolean')
      assert.ok(segment.line.length >= 2)
    }
  }

  // The Shanghai trip went by train, so some of its stretches are dashed.
  assert.ok(body.trips['2025-shanghai'].some((segment) => segment.straight))
})

test('GET /v2/routes is worked out once per revision, and again once the revision moves on', async () => {
  const { env, sqlite } = setUpWithData()
  const kept = () => readKept(sqlite)
  const first = (await get(env, '/v2/routes')).body

  assert.deepEqual(kept(), first)

  // A trip with nothing in it any more, as a write past the Worker (data:push) leaves it.
  sqlite.exec(`UPDATE meta SET value = CAST(value AS INTEGER) + 1 WHERE key = 'revision'`)
  sqlite.exec(`UPDATE collections SET deleted_at = '${now}' WHERE key = '2025-shanghai'`)

  const second = (await get(env, '/v2/routes')).body

  assert.equal(second.revision, first.revision + 1)
  assert.ok(!('2025-shanghai' in second.trips))
  assert.deepEqual(kept(), second)
})

test('GET /v2/routes has an ETag of its routes, which a new revision with the same routes keeps', async () => {
  const { env, sqlite } = setUpWithData()
  const first = await handle(
    new Request('https://api.test/v2/routes', { headers: { Authorization: `Bearer ${token}` } }),
    env,
  )
  const etag = first.headers.get('ETag')

  assert.equal(first.status, 200)
  assert.match(etag, /^"[0-9a-f]{32}"$/)

  sqlite.exec(`UPDATE meta SET value = CAST(value AS INTEGER) + 1 WHERE key = 'revision'`)

  const unchanged = await handle(
    new Request('https://api.test/v2/routes', {
      headers: { Authorization: `Bearer ${token}`, 'If-None-Match': etag },
    }),
    env,
  )

  assert.equal(unchanged.status, 304)
  assert.equal(unchanged.headers.get('ETag'), etag)
  assert.equal(readKept(sqlite).revision, 2, 'worked out again for the new revision')

  sqlite.exec(`UPDATE meta SET value = CAST(value AS INTEGER) + 1 WHERE key = 'revision'`)
  sqlite.exec(`UPDATE collections SET deleted_at = '${now}' WHERE key = '2025-shanghai'`)

  const changed = await handle(
    new Request('https://api.test/v2/routes', {
      headers: { Authorization: `Bearer ${token}`, 'If-None-Match': etag },
    }),
    env,
  )

  assert.equal(changed.status, 200)
  assert.notEqual(changed.headers.get('ETag'), etag)
})

test('a fill keeps what GET /v2/routes answers, of the revision its own write took', async () => {
  const { env, sqlite } = setUpWithData()
  const driveKey = Object.keys(snapshot.routes).find((key) => !key.startsWith('train:'))

  sqlite.prepare(`DELETE FROM routes WHERE key = ?`).run(driveKey)

  const route = snapshot.routes[driveKey]
  const result = await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, async () => route)
  const revision = Number(
    sqlite.prepare(`SELECT value FROM meta WHERE key = 'revision'`).get().value,
  )
  const kept = readKept(sqlite)

  assert.equal(result.fetched, 1)
  assert.equal(kept.revision, revision)
  assert.deepEqual((await get(env, '/v2/routes')).body, kept)
})

test('POST /v2/routes is the owner’s', async () => {
  const { env } = setUpWithData()

  assert.equal((await call(env, 'POST', '/v2/routes', { auth: null })).status, 401)

  const { status, body } = await call(env, 'POST', '/v2/routes', owner)

  assert.equal(status, 200)
  assert.deepEqual(body, { fetched: 0, removed: 0, failed: 0, left: 0 })
})

test('a write the site shows brings the routes up to date before calling the deploy hook, when the trips see it', async () => {
  const { env, sqlite } = setUpWithData()
  const order = []
  const realFetch = globalThis.fetch

  globalThis.fetch = async (url) => {
    order.push(new Request(url).url.startsWith('https://deploy.test') ? 'deploy' : 'route')
    return new Response('{}', { status: 200 })
  }

  try {
    const before = (await get(env, '/v2/routes')).body
    const moment = snapshot.moments.find(
      (record) => record.published && !record.hidden && record.places.length > 0,
    )
    const write = async (changed) => {
      const pending = []

      order.length = 0
      await publishMoments(
        { ...env, DEPLOY_HOOK_URL: 'https://deploy.test/hook' },
        { moments: [changed] },
        { context: { waitUntil: (promise) => pending.push(promise) } },
      )
      await Promise.all(pending)
    }

    // Every leg gone, which a fill would fetch.
    sqlite.prepare(`DELETE FROM routes`).run()

    // Words alone: the trips don't see them, so the routes aren't touched and their
    // answer is carried on to the write's revision.
    await write({ ...moment, text: `${moment.text}!` })

    assert.deepEqual(order, ['deploy'])
    assert.deepEqual(readKept(sqlite), { revision: before.revision + 1, trips: before.trips })

    // Hidden, it leaves the trips, so the routes are brought up to date first.
    await write({ ...moment, text: `${moment.text}!`, hidden: true })

    assert.ok(order.includes('route'))
    assert.equal(order.at(-1), 'deploy')
  } finally {
    globalThis.fetch = realFetch
  }
})

test("a trip's public check-ins are stops its route is fetched through, its private ones not", async () => {
  const { env } = setUpWithData()
  const realFetch = globalThis.fetch
  const checkin = (seed, at, visibility) => ({
    uid: getStableUlid(at, seed),
    at,
    place: 'wai-tan',
    parts: { checkin: { v: 1, venue: '外滩', source: { app: 'phone' } } },
    ...(visibility ? { visibility } : {}),
    createdAt: at,
    updatedAt: at,
  })

  // The write's own fill and deploy reach no network here.
  globalThis.fetch = async () => new Response('{}', { status: 500 })

  try {
    const hidden = await call(env, 'POST', '/v2/changes', {
      body: { entries: [checkin('hidden', '2026-04-04T12:00:00+08:00', 'private')] },
    })
    assert.equal(hidden.status, 200)
    const asked = []
    const record = async (leg) => {
      asked.push(leg)
      return {
        coordinates: [
          [leg.from.longitude, leg.from.latitude],
          [leg.to.longitude, leg.to.latitude],
        ],
        distance: 1,
        duration: 1,
      }
    }

    await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, record)
    assert.deepEqual(asked, [], 'a private check-in is no stop')

    const shown = await call(env, 'POST', '/v2/changes', {
      body: { entries: [checkin('shown', '2026-04-04T13:00:00+08:00')] },
    })
    assert.equal(shown.status, 200)
    await fillRoutes({ db: env.DB, bucket: env.BUCKET, now }, record)
    assert.ok(
      asked.some((leg) => leg.from.id === 'wai-tan' || leg.to.id === 'wai-tan'),
      'the legs to and from a public one are fetched',
    )
  } finally {
    globalThis.fetch = realFetch
  }
})

test('a metro leg is found on the networks kept here, with nothing fetched', async () => {
  const fetchRoute = createRouteFetcher(() => {
    throw new Error('A metro leg asks no router')
  })
  // Suzhou's line 1, end to end: about 25 km of track.
  const route = await fetchRoute({
    by: 'metro',
    from: { latitude: 31.277, longitude: 120.514, name: 'West' },
    to: { latitude: 31.3286, longitude: 120.7517, name: 'East' },
  })

  assert.ok(route.distance > 24_000 && route.distance < 26_500)
  assert.ok(route.coordinates.length > 5)
  assert.equal(
    await fetchRoute({
      by: 'metro',
      from: { latitude: 30, longitude: 120, name: 'Nowhere' },
      to: { latitude: 31.3286, longitude: 120.7517, name: 'East' },
    }),
    undefined,
  )
})
