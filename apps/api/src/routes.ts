import metroLines from './metro/metro-lines.json' with { type: 'json' }
import { SITE_HOST } from './site.ts'
import {
  placesSchema,
  routeSchema,
  travelModeOf,
  tripRecordSchema,
  type Place,
  type Places,
  type Route,
  type TripRecord,
} from '@hyoban/data-spec'
import {
  buildTrip,
  compareMoments,
  getLegKey,
  getLineKm,
  getLooseRides,
  getMetroLegKey,
  getTrainLegKey,
  getTripSegments,
  isInTrip,
  isRoadMode,
  routeMetro,
  getDistanceKm,
  simplifyLine,
  trimReversals,
  trimTurnBacks,
  type Trip,
  type TripDefinition,
  type TripLocation,
  type TripMoment,
  type MetroNetwork,
  type TripRoute,
} from '@hyoban/trip-map'
import {
  collectionSchema,
  collectionToTrip,
  entryToMoment,
  getPublicEntry,
  getRideTimes,
  isMomentEntry,
} from '@hyoban/data-spec/entry'
import pLimit from 'p-limit'
import {
  placesQuery,
  readAll,
  revisionQuery,
  routesQuery,
  toRecordsByKey,
  toRevision,
  TRIP_ROUTES,
  TRIP_ROUTES_ETAG,
  TRIP_ROUTES_REVISION,
  type Database,
} from './database.ts'
import { REVISION, routeRow } from './rows.ts'
import { commit, toEntry, upsert, type WriteContext } from './writes.ts'

// The trips' routes. Each leg between two consecutive places of a trip is driven along
// the road FOSSGIS's public Valhalla finds, or for a train leg along the rail line
// OpenRailRouting's public demo finds between the places' stations, neither needing a key,
// so the app can route its own trips the same way; a metro leg along the tracks of the
// networks kept in `metro/metro-lines.json`, found here with nothing asked; a ferry or a
// flight is drawn straight. After a write the site shows, the API works out every leg the
// published trips have, fetches the ones it doesn't have yet, and marks deleted the ones
// no trip has any more, so the site's build and the app read the same routes. Rides no trip
// draws (trip-map's `getLooseRides`) have their legs fetched the same way, for the site's map.

/** A place's point to route from: its station for a train, else the place. */
type Point = Readonly<{ latitude: number; longitude: number; name: string }>

/**
 * A leg to fetch: a drive between two places, a rail line between their stations (through
 * the stations it called at on the way, `via`, when its record says), or a metro ride
 * between the stations nearest them.
 */
export type Leg = Readonly<{
  by: 'car' | 'metro' | 'train'
  from: Point
  to: Point
  via?: readonly Readonly<{ latitude: number; longitude: number; name?: string }>[]
}>

/** Fetches one leg's route; undefined when there is none, as for a drive across the sea. */
export type RouteFetcher = (leg: Leg) => Promise<Route | undefined>

/** About 5 m; keeps to the road zoomed in to a street, without storing every road vertex. */
const SIMPLIFY_TOLERANCE = 0.00005

/**
 * How many legs one write fetches at most, so a Worker stays well inside its limit on
 * requests; the rest are fetched after the next write.
 */
export const FETCHES_PER_RUN = 30

/**
 * How many requests one fetcher makes at most, as a train through its stations, asking more
 * than one profile, may make many: a leg that would go over it is left for the next run.
 */
export const REQUESTS_PER_RUN = 40

/** Thrown by a fetcher that has made its `REQUESTS_PER_RUN`: the leg waits for the next run. */
export class RouteBudgetSpent extends Error {
  constructor() {
    super('This run has asked the routers enough')
  }
}

/**
 * How many legs are fetched at once: few, as the public routers ask, and still enough for
 * a run to stay inside `waitUntil`'s time.
 */
const FETCHES_AT_ONCE = 2

/**
 * Where `meta` keeps the keys of the legs the routers found no way along, as a drive
 * across the sea, so they are drawn straight and not asked for again; a moved place is
 * another leg, and asked for.
 */
const NO_ROUTE = 'routes_none'

/**
 * Where `meta` keeps the keys of the legs to route again, over the routes they have, as
 * after a change of router: each fill takes its batch from them as from the missing ones,
 * and a leg keeps its old route until its new one comes.
 */
const AGAIN = 'routes_again'

/** What each kind of leg follows, as the log names it. */
const WAYS = { car: 'road', metro: 'metro line', train: 'rail line' } as const

/** What the trips are built from, read at one revision. */
export async function readTripInputs(db: Database) {
  const [revision, places, collections, entryRows, routes, none, again] = await readAll(db, [
    revisionQuery(db),
    placesQuery(db),
    db.prepare(`SELECT record FROM collections WHERE deleted_at IS NULL ORDER BY start_day, key`),
    // Moments for the stops, and marks and check-ins for the waypoints.
    db.prepare(
      `SELECT record FROM entries WHERE deleted_at IS NULL AND (kind IN ('moment', 'mark') OR json_type(record, '$.parts.checkin') IS NOT NULL)`,
    ),
    routesQuery(db),
    db.prepare(`SELECT value FROM meta WHERE key = ?1`).bind(NO_ROUTE),
    db.prepare(`SELECT value FROM meta WHERE key = ?1`).bind(AGAIN),
  ])
  const [noRoute] = none as { value: string }[]
  const [routeAgain] = again as { value: string }[]
  const entries = (entryRows as { record: string }[]).map((row) => toEntry(row))

  return {
    revision: toRevision(revision),
    places: placesSchema.parse(toRecordsByKey(places)),
    trips: (collections as { record: string }[]).map((row) =>
      tripRecordSchema.parse(
        collectionToTrip(collectionSchema.parse(JSON.parse(row.record)), entries),
      ),
    ),
    // As the site takes them: Moments published and not private.
    moments: entries
      .filter((entry) => isMomentEntry(entry) && entry.published && entry.visibility !== 'private')
      .map((entry) => {
        const ride = getRideTimes(entry)

        return { ...entryToMoment(entry), ...(ride ? { ride } : {}) }
      }),
    // What the map places that happened, as the site takes them: published Moments and
    // check-ins the public sees at a place, none planned, with how each was reached.
    records: entries.flatMap((entry) => {
      const shown = getPublicEntry(entry)

      if (
        !shown?.published ||
        !shown.place ||
        shown.planned ||
        (!isMomentEntry(shown) && !shown.parts.checkin)
      ) {
        return []
      }

      const ride = getRideTimes(entry)

      return [
        {
          at: shown.at,
          place: shown.place,
          uid: shown.uid,
          ...(shown.order === undefined ? {} : { order: shown.order }),
          ...(shown.reachedBy ? { reachedBy: travelModeOf(shown.reachedBy) } : {}),
          ...(ride ? { ride } : {}),
        },
      ]
    }),
    routes: toRecordsByKey(routes) as Record<string, TripRoute>,
    noRoute: new Set<string>(noRoute ? (JSON.parse(noRoute.value) as string[]) : []),
    again: new Set<string>(routeAgain ? (JSON.parse(routeAgain.value) as string[]) : []),
  }
}

type TripInputs = Awaited<ReturnType<typeof readTripInputs>>

/** The published trips, each with its legs' routes where `routes` has them. */
export function buildTrips(
  { places, trips, moments }: TripInputs,
  routes: Readonly<Record<string, TripRoute>> = {},
) {
  const resolveLocation = (id: string): TripLocation & Partial<Pick<Place, 'station'>> => {
    const place = places[id]

    if (!place) {
      throw new Error(`Unknown place id "${id}".`)
    }

    return { id, ...place }
  }
  // As the site takes them: visible Moments with their known places, oldest first.
  const visible = moments
    .map((moment) => ({
      dateKey: moment.occurredAt.slice(0, 10),
      locations: moment.places.filter((id) => id in places).map(resolveLocation),
      occurredAt: moment.occurredAt,
      order: moment.order,
      ...(moment.reachedBy ? { reachedBy: travelModeOf(moment.reachedBy) } : {}),
      ...(moment.ride ? { ride: moment.ride } : {}),
      uid: moment.uid,
    }))
    .sort(compareMoments)

  return trips
    .map((trip) => buildTrip(toDefinition(trip), visible, { resolveLocation, routes }))
    .filter((trip) => trip.stops.length > 0)
}

/** The rides no trip draws, each built as a trip of its own, with its legs' routes where `routes` has them. */
export function buildLooseRides(
  { places, trips, records }: TripInputs,
  routes: Readonly<Record<string, TripRoute>> = {},
) {
  const resolveLocation = (id: string): TripLocation => ({ id, ...places[id]! })
  const definitions = trips.map(toDefinition)
  // Only what happened: none in the time of a trip not yet taken.
  const lived = records
    .filter(
      (record) =>
        record.place in places &&
        !definitions.some((trip) => trip.planned && isInTrip(trip, record.at)),
    )
    .map((record) => ({
      dateKey: record.at.slice(0, 10),
      locations: [resolveLocation(record.place)],
      occurredAt: record.at,
      order: record.order,
      reachedBy: record.reachedBy,
      ride: record.ride,
      uid: record.uid,
    }))
    .sort(compareMoments)

  return getLooseRides(lived, definitions).map((ride) =>
    buildTrip(ride.definition, ride.records, { resolveLocation, routes }),
  )
}

/**
 * Every leg the trips need fetched, by its key: legs along the roads not taken back the
 * same way (driven, walked, cycled or by bus, one road route for all), trains and metros.
 */
export function getNeededLegs(trips: readonly Pick<Trip<TripMoment>, 'legs'>[], places: Places) {
  const legs = new Map<string, Leg>()

  for (const trip of trips) {
    for (const leg of trip.legs) {
      // A ride with records on board is fetched whole, between its own ends.
      const ends = leg.ride ?? leg

      if (leg.by === 'train') {
        const station = (id: string, point: Point): Point => places[id]?.station ?? point

        legs.set(getTrainLegKey(ends.from, ends.to, leg.via), {
          by: 'train',
          from: station(ends.from.id, ends.from),
          to: station(ends.to.id, ends.to),
          ...(leg.via ? { via: leg.via } : {}),
        })
        continue
      }

      if (leg.by === 'metro') {
        legs.set(getMetroLegKey(ends.from, ends.to), { by: 'metro', from: ends.from, to: ends.to })
        continue
      }

      const key = getLegKey(ends.from, ends.to)
      const [from, to] = key.split(';')

      // A way back the same way reuses the route there, reversed.
      if (isRoadMode(leg.by) && !leg.retraced && from !== to) {
        legs.set(key, { by: 'car', from: ends.from, to: ends.to })
      }
    }
  }

  return legs
}

/**
 * Brings the routes up to date with the trips: fetches the legs missing, up to
 * `FETCHES_PER_RUN`, and marks deleted the ones no trip needs, in one transaction and
 * none when nothing changed, and keeps what `GET /v2/routes` answers from what it read,
 * so the trips aren't read again for it. A leg with no route is remembered, and one that
 * failed, or that the fetcher had no requests left for, is asked for again the next time.
 * Returns what it did.
 */
export async function fillRoutes(context: WriteContext, fetchRoute: RouteFetcher) {
  const { db } = context
  const inputs = await readTripInputs(db)
  const existing = inputs.routes
  const needed = getNeededLegs([...buildTrips(inputs), ...buildLooseRides(inputs)], inputs.places)
  // The legs with no route first, then the ones to route again.
  const missing = [...needed]
    .filter(([key]) => inputs.again.has(key) || (!(key in existing) && !inputs.noRoute.has(key)))
    .sort(([first], [second]) => Number(first in existing) - Number(second in existing))
  const noRoute = new Set([...inputs.noRoute].filter((key) => needed.has(key)))
  const again = new Set([...inputs.again].filter((key) => needed.has(key)))
  // A leg routed again that now has no way along it loses its old route.
  const lost: string[] = []
  let failed = 0
  let deferred = 0
  const answers = await pLimit(FETCHES_AT_ONCE).map(
    missing.slice(0, FETCHES_PER_RUN),
    async ([key, leg]) => {
      try {
        const route = await fetchRoute(leg)

        again.delete(key)

        if (route) {
          return [key, routeSchema.parse(route)] as const
        }

        if (key in existing) {
          lost.push(key)
        }

        noRoute.add(key)
        console.warn(`No ${WAYS[leg.by]} for ${leg.from.name} → ${leg.to.name}; drawn straight`)
      } catch (caught) {
        if (caught instanceof RouteBudgetSpent) {
          deferred += 1
          return undefined
        }

        failed += 1
        console.error(`Fetching ${leg.from.name} → ${leg.to.name} failed`, caught)
      }

      return undefined
    },
  )
  const fetched = new Map(answers.filter((answer) => answer !== undefined))
  const unused = [...Object.keys(existing).filter((key) => !needed.has(key)), ...lost]
  // As readTripInputs takes the routes it reads: checked, as the spec has them.
  const routes = Object.fromEntries(
    Object.entries({ ...existing, ...Object.fromEntries(fetched) }).filter(
      ([key]) => !lost.includes(key),
    ),
  ) as Record<string, TripRoute>
  const changes = fetched.size > 0 || unused.length > 0
  // A commit takes the next revision, and the answer is of that one.
  const revision = inputs.revision + (changes ? 1 : 0)
  const answer = await answerTripRoutes(buildTrips(inputs, routes), revision)
  const keep = keepTripRoutes(db, answer, revision)

  if (!sameKeys(noRoute, inputs.noRoute)) {
    keep.push(
      db
        .prepare(
          `INSERT INTO meta (key, value) VALUES (?1, ?2)
           ON CONFLICT (key) DO UPDATE SET value = excluded.value`,
        )
        .bind(NO_ROUTE, JSON.stringify([...noRoute].sort())),
    )
  }

  if (!sameKeys(again, inputs.again)) {
    keep.push(
      db
        .prepare(
          `INSERT INTO meta (key, value) VALUES (?1, ?2)
           ON CONFLICT (key) DO UPDATE SET value = excluded.value`,
        )
        .bind(AGAIN, JSON.stringify([...again].sort())),
    )
  }

  if (changes) {
    await commit(context, [
      ...[...fetched].map(([key, route]) => upsert(db, 'routes', routeRow(key, route))),
      ...unused.map((key) =>
        db
          .prepare(`UPDATE routes SET deleted_at = ?1, rev = ${REVISION} WHERE key = ?2`)
          .bind(context.now, key),
      ),
      ...keep,
    ])
  } else {
    await db.batch(keep)
  }

  return {
    fetched: fetched.size,
    removed: unused.length,
    failed,
    left: Math.max(0, missing.length - FETCHES_PER_RUN) + deferred,
  }
}

/**
 * Has every drive, every train or every leg the trips have routed again by the fills to come,
 * as after the way they are routed changed or routes are kept finer; returns how many.
 */
export async function routeAgain(db: Database, which: 'all' | 'drives' | 'trains') {
  const inputs = await readTripInputs(db)
  const legs = [
    ...getNeededLegs([...buildTrips(inputs), ...buildLooseRides(inputs)], inputs.places),
  ]
    .filter(
      ([key, leg]) =>
        (which === 'all' || leg.by === (which === 'drives' ? 'car' : 'train')) &&
        key in inputs.routes,
    )
    .map(([key]) => key)

  await db
    .prepare(
      `INSERT INTO meta (key, value) VALUES (?1, ?2)
       ON CONFLICT (key) DO UPDATE SET value = excluded.value`,
    )
    .bind(AGAIN, JSON.stringify(legs.sort()))
    .run()

  return legs.length
}

/** `GET /v2/routes`: the JSON text it answers, and an ETag of the routes in it. */
export interface TripRoutes {
  text: string
  etag: string
}

/** The trips of `GET /v2/routes` as JSON text, the same as `meta` keeps it, and their ETag. */
interface KeptRoutes {
  trips: string
  packed: string
  etag: string
}

/** Text gzipped, in base64, as `meta` keeps it. */
export async function pack(text: string) {
  const stream = new Blob([text]).stream().pipeThrough(new CompressionStream('gzip'))
  const bytes = new Uint8Array(await new Response(stream).arrayBuffer())
  let binary = ''

  // A piece at a time: a call takes only so many arguments.
  for (let start = 0; start < bytes.length; start += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(start, start + 0x8000))
  }

  return btoa(binary)
}

/** The text `pack` was given. */
export async function unpack(packed: string) {
  const bytes = Uint8Array.from(atob(packed), (character) => character.charCodeAt(0))
  const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'))

  return new Response(stream).text()
}

/**
 * Each published trip's route, as fine as its legs are kept: drives one after another
 * as one stretch, and each train, plane or ferry as a stretch of its own, drawn dashed.
 * Worked out from every Moment, so the trips are kept in `meta` as the JSON text they
 * are served as, with the revision they are of, and only worked out again once the
 * revision has moved on, by a write the trips see or one that came past the Worker; a
 * write they don't see carries them on to its revision. Its ETag is of the routes alone,
 * so a client that has them hears they haven't changed even when the revision has.
 */
export async function readTripRoutes(db: Database): Promise<TripRoutes> {
  const kept = await db
    .prepare(
      `SELECT CAST(revision.value AS INTEGER) AS revision, trips.value AS packed, etag.value AS etag
       FROM meta AS revision
       JOIN meta AS kept ON kept.key = ?1 AND kept.value = revision.value
       JOIN meta AS trips ON trips.key = ?2
       JOIN meta AS etag ON etag.key = ?3
       WHERE revision.key = 'revision'`,
    )
    .bind(TRIP_ROUTES_REVISION, TRIP_ROUTES, TRIP_ROUTES_ETAG)
    .first<{ revision: number; packed: string; etag: string }>()

  if (kept) {
    return toAnswer({ trips: await unpack(kept.packed), etag: kept.etag }, kept.revision)
  }

  const inputs = await readTripInputs(db)
  const answer = await answerTripRoutes(buildTrips(inputs, inputs.routes), inputs.revision)

  await db.batch(keepTripRoutes(db, answer, inputs.revision))

  return toAnswer(answer, inputs.revision)
}

async function answerTripRoutes(
  trips: ReturnType<typeof buildTrips>,
  revision: number,
): Promise<KeptRoutes & { revision: number }> {
  const text = JSON.stringify(
    Object.fromEntries(trips.map((trip) => [trip.id, getTripSegments(trip)])),
  )
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text))
  const hex = [...new Uint8Array(digest).slice(0, 16)]
    .map((byte) => byte.toString(16).padStart(2, '0'))
    .join('')

  return { trips: text, packed: await pack(text), etag: `"${hex}"`, revision }
}

function toAnswer(
  { trips, etag }: Pick<KeptRoutes, 'etag' | 'trips'>,
  revision: number,
): TripRoutes {
  return { text: `{"revision":${revision},"trips":${trips}}`, etag }
}

/**
 * Keeps an answer, if the database is still at the revision it is of: a write that came
 * in since has it worked out again.
 */
function keepTripRoutes(db: Database, { packed, etag }: KeptRoutes, revision: number) {
  return [
    [TRIP_ROUTES, packed],
    [TRIP_ROUTES_ETAG, etag],
    [TRIP_ROUTES_REVISION, String(revision)],
  ].map(([key, value]) =>
    db
      .prepare(
        `INSERT INTO meta (key, value) SELECT ?1, ?2 WHERE ${REVISION} = ?3
         ON CONFLICT (key) DO UPDATE SET value = excluded.value`,
      )
      .bind(key, value, revision),
  )
}

function sameKeys(first: ReadonlySet<string>, second: ReadonlySet<string>) {
  return first.size === second.size && [...first].every((key) => second.has(key))
}

/**
 * Fetches drive legs from Valhalla and train legs from OpenRailRouting; a metro leg is found
 * on the networks kept here, with nothing fetched.
 */
export function createRouteFetcher(
  fetcher: typeof fetch = fetch,
  budget = REQUESTS_PER_RUN,
): RouteFetcher {
  let asked = 0
  const counted: typeof fetch = (input, init) => {
    if (asked >= budget) {
      throw new RouteBudgetSpent()
    }

    asked += 1
    return fetcher(input, init)
  }

  return async (leg) =>
    leg.by === 'metro'
      ? findMetro(leg)
      : leg.by === 'train'
        ? fetchRail(leg, counted)
        : fetchDrive(leg, counted)
}

function findMetro({ from, to }: Leg) {
  const route = routeMetro(metroLines as unknown as MetroNetwork, from, to)

  return route && { ...route, coordinates: simplify(route.coordinates) }
}

/** Both public servers ask to be told who is calling. */
const USER_AGENT = `${SITE_HOST} trip routes`

/**
 * Valhalla's answers for a leg it will never route: no road near a place (171), longer
 * than its 1,500 km limit (154), or no path between them (442, 443).
 */
const NO_PATH = new Set([154, 171, 442, 443])

async function fetchDrive({ from, to }: Leg, fetcher: typeof fetch) {
  const url = new URL('https://valhalla1.openstreetmap.de/route')
  url.searchParams.set(
    'json',
    JSON.stringify({
      locations: [
        { lat: from.latitude, lon: from.longitude },
        { lat: to.latitude, lon: to.longitude },
      ],
      costing: 'auto',
      directions_type: 'none',
    }),
  )

  const response = await fetcher(url, { headers: { 'User-Agent': USER_AGENT } })
  const body = (await response.json()) as {
    error_code?: number
    error?: string
    trip?: { legs: { shape: string }[]; summary: { length: number; time: number } }
  }

  if (body.error_code !== undefined && NO_PATH.has(body.error_code)) {
    return undefined
  }

  const [leg] = body.trip?.legs ?? []

  if (!response.ok || !body.trip || !leg) {
    throw new Error(`Valhalla answered ${response.status}: ${body.error ?? body.error_code}`)
  }

  // Without the spurs it drives on and back to reach a place from the far side of the
  // road, its distance and time shortened by as much.
  const line = decodePolyline(leg.shape)
  const trimmed = trimTurnBacks(line)
  const routedKm = getLineKm(line)
  const kept = routedKm > 0 ? getLineKm(trimmed) / routedKm : 1

  return {
    coordinates: simplify(trimmed),
    distance: Math.round(body.trip.summary.length * 1000 * kept),
    duration: Math.round(body.trip.summary.time * kept),
  }
}

/** A line in Valhalla's encoded polyline, six decimal places, as (longitude, latitude). */
export function decodePolyline(text: string): [number, number][] {
  const line: [number, number][] = []
  let index = 0
  let latitude = 0
  let longitude = 0
  const next = () => {
    let result = 0
    let shift = 0
    let byte: number

    do {
      byte = text.charCodeAt(index++) - 63
      result |= (byte & 0x1f) << shift
      shift += 5
    } while (byte >= 0x20)

    return result & 1 ? ~(result >> 1) : result >> 1
  }

  while (index < text.length) {
    latitude += next()
    longitude += next()
    line.push([longitude / 1e6, latitude / 1e6])
  }

  return line
}

/**
 * OpenRailRouting's ways to route a train: `tgv_all` first, as a high-speed train runs; the
 * others when its way is a long way round, as it is where it can't take a line OpenStreetMap
 * tags in a way it doesn't expect.
 */
const RAIL_PROFILES = ['tgv_all', 'all_tracks', 'non_tgv'] as const

/** How much longer than the straight line a train's way may be before the others are asked. */
const RAIL_DETOUR = 1.3

/** How much shorter another way must be to be taken over `tgv_all`'s. */
const RAIL_SHORTER = 0.75

/**
 * A train's line: between each two stations it called at in turn (its ends, and `via` on the
 * way), as `fetchRailPiece` finds it, one after another. A piece with no way along it is
 * straight, with no time of its own; none found at all is undefined.
 */
async function fetchRail(leg: Leg, fetcher: typeof fetch) {
  const stops = [leg.from, ...(leg.via ?? []), leg.to]
  const coordinates: (readonly [number, number])[] = []
  let distance = 0
  let duration = 0
  let found = false

  for (let index = 1; index < stops.length; index += 1) {
    const [from, to] = [stops[index - 1]!, stops[index]!]
    const piece = await fetchRailPiece(from, to, fetcher)
    const line = piece?.coordinates ?? [
      [from.longitude, from.latitude],
      [to.longitude, to.latitude],
    ]

    found ||= piece !== undefined
    coordinates.push(...(coordinates.length > 0 ? line.slice(1) : line))
    distance += piece?.distance ?? getDistanceKm(from, to) * 1000
    duration += piece?.duration ?? 0
  }

  return found
    ? {
        coordinates: simplify(coordinates),
        distance: Math.round(distance),
        duration: Math.round(duration),
      }
    : undefined
}

/**
 * A train's way between two stations it called at in turn: `tgv_all`'s, or, where that goes
 * a long way round, the shortest of the others when much shorter, at `tgv_all`'s speed.
 */
async function fetchRailPiece(from: StationPoint, to: StationPoint, fetcher: typeof fetch) {
  const [first, ...others] = RAIL_PROFILES
  const fastest = await askRail(from, to, first, fetcher)
  const straight = getDistanceKm(from, to) * 1000
  let way = fastest

  if (!fastest || fastest.distance > RAIL_DETOUR * straight) {
    for (const profile of others) {
      const other = await askRail(from, to, profile, fetcher)

      if (other && (!way || other.distance < (way === fastest ? RAIL_SHORTER : 1) * way.distance)) {
        // At the speed the high-speed way runs, where there is one: the others run slower.
        way = fastest
          ? { ...other, duration: (other.distance * fastest.duration) / fastest.distance }
          : other
      }
    }
  }

  return way
}

type StationPoint = Readonly<{ latitude: number; longitude: number }>

/**
 * One profile's way, without what it runs out and back along (trip-map's `trimReversals`),
 * its distance and time shortened by as much; undefined when it finds none.
 */
async function askRail(
  from: StationPoint,
  to: StationPoint,
  profile: (typeof RAIL_PROFILES)[number],
  fetcher: typeof fetch,
) {
  const url = new URL('https://routing.openrailrouting.org/route')
  url.searchParams.append('point', `${from.latitude},${from.longitude}`)
  url.searchParams.append('point', `${to.latitude},${to.longitude}`)
  url.searchParams.set('profile', profile)
  url.searchParams.set('points_encoded', 'false')
  url.searchParams.set('instructions', 'false')

  // The demo turns away requests without a User-Agent of their own.
  const response = await fetcher(url, { headers: { 'User-Agent': USER_AGENT } })
  const body = (await response.json()) as {
    message?: string
    paths?: { points: { coordinates: [number, number][] }; distance: number; time: number }[]
  }
  const [path] = body.paths ?? []

  if (!response.ok || !path) {
    if (body.message?.includes('not found')) {
      return undefined
    }

    throw new Error(`OpenRailRouting answered ${response.status}: ${body.message}`)
  }

  const line = path.points.coordinates
  const trimmed = trimReversals(line)
  const routedKm = getLineKm(line)
  const kept = routedKm > 0 ? getLineKm(trimmed) / routedKm : 1

  return {
    coordinates: trimmed,
    distance: path.distance * kept,
    duration: (path.time / 1000) * kept,
  }
}

function simplify(line: readonly (readonly [number, number])[]) {
  return simplifyLine(line, SIMPLIFY_TOLERANCE).map(
    ([longitude, latitude]) =>
      [Number(longitude.toFixed(5)), Number(latitude.toFixed(5))] as [number, number],
  )
}

/** The trip-map model's view of a record: legs as tuples, and no covers (they're uids). */
function toDefinition(record: TripRecord): TripDefinition {
  return {
    end: record.end,
    ...(record.endAt === undefined ? {} : { endAt: record.endAt }),
    id: record.id,
    ...(record.planned ? { planned: true as const } : {}),
    sameWayBack: record.sameWayBack.map(({ from, to }) => [from, to] as const),
    start: record.start,
    ...(record.startAt === undefined ? {} : { startAt: record.startAt }),
    straightLegs: record.straightLegs.map(({ from, to, by }) => [from, to, by] as const),
    title: record.title,
    waypoints: record.waypoints.map(({ at, place, by, ride }) => ({
      ...(at === undefined ? {} : { at }),
      ...(by ? { by: travelModeOf(by) } : {}),
      ...(ride ? { ride } : {}),
      location: place,
    })),
  }
}
