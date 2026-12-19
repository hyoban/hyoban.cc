import { cutLine, getDistanceKm, getGreatCircle, type Coordinates } from './geo.ts'
import type { MapLocation } from './locations.ts'

/**
 * A place the route passes through without a Moment there. `at` is a date or an
 * ISO timestamp with offset; a waypoint without `at` follows the waypoint before it.
 */
export type TripWaypointDefinition = Readonly<{
  at?: string
  /** How it was reached from the place before it, when its record says: over `straightLegs`. */
  by?: TravelMode
  location: string
  /** The ride that reached it, when its times are known: see `TripRide`. */
  ride?: TripRide
}>

/**
 * When the ride that reached a place left and arrived, as timestamps: what was recorded
 * between the two was on board, so its place is drawn along the ride's line at that share
 * of the ride's time instead of bending the line to it. Without `arrives`, the ride lasts
 * until the place reached. `via` are the stations it called at on the way, in order, which
 * a train's line runs through.
 */
export type TripRide = Readonly<{
  arrives?: string | undefined
  departs?: string | undefined
  via?: readonly TripStation[] | undefined
}>

/** A station a ride called at on its way. */
export type TripStation = Readonly<{ latitude: number; longitude: number; name?: string }>

export type TripDefinition = Readonly<{
  /** Photos for the intro and summary, as `<moment id>/<file>`, best first. */
  covers?: readonly string[]
  end: string
  id: string
  /** Default background music, an id from apps/web/src/data/music.ts. */
  music?: string
  /** A trip not yet taken: its stops are what was written into its plan. */
  planned?: true
  /**
   * Places driven back the way they came, as `[from, to]` location ids: the drive back
   * from `to` follows the road route from `from`, reversed, rather than its own.
   */
  sameWayBack?: readonly (readonly [string, string])[]
  start: string
  /** When on its first day it began, and on its last it ended, when known to the minute. */
  startAt?: string
  endAt?: string
  /**
   * Legs between two location ids noted as not driven, for those whose arriving record
   * doesn't say how it was reached (a waypoint's or Moment's `by` wins). See `TravelMode`.
   */
  straightLegs?: readonly (readonly [string, string, Exclude<TravelMode, 'car'>])[]
  title: string
  waypoints?: readonly TripWaypointDefinition[]
}>

export type TripLocation = MapLocation & { id: string }

/**
 * A driving route between two places, or a rail line for a train leg, fetched once and
 * kept (hyoban.cc keeps them in its API).
 */
export type TripRoute = Readonly<{
  coordinates: readonly (readonly [number, number])[]
  /** Metres along the route. */
  distance: number
  /** Seconds of driving without traffic, as Mapbox estimates it. */
  duration?: number
}>

/**
 * How a leg was travelled. Car, walking, bike and bus follow the road route; a plane its
 * great circle; a ferry goes straight; a train follows its rail line and a metro its tracks
 * once one is cached, otherwise straight. All but the road ones are drawn dashed.
 */
export type TravelMode = 'bike' | 'bus' | 'car' | 'ferry' | 'metro' | 'plane' | 'train' | 'walk'

const TRAVEL_MODES: readonly TravelMode[] = [
  'bike',
  'bus',
  'car',
  'ferry',
  'metro',
  'plane',
  'train',
  'walk',
]

/** Whether a leg taken this way follows the road route between its places. */
export function isRoadMode(mode: TravelMode) {
  return mode === 'car' || mode === 'walk' || mode === 'bike' || mode === 'bus'
}

export type TripLeg = Readonly<{
  by: TravelMode
  from: TripLocation
  /** Driven back along the route the other way (see `sameWayBack`), so not fetched. */
  retraced?: true
  /**
   * The whole ride this leg is a piece of, between places with records on board in between
   * (see `TripRide`): its route is fetched for these ends, and cut where they were.
   */
  ride?: Readonly<{ from: TripLocation; to: TripLocation }>
  route?: TripRoute
  to: TripLocation
  /** A train's stations on the way (see `TripRide`), which its route is fetched through. */
  via?: readonly TripStation[]
}>

/** What `buildTrip` needs of a Moment: when it was, and the places it names. */
export type TripMoment = Readonly<{
  dateKey: string
  locations: readonly TripLocation[]
  occurredAt: string
  /** How its first place was reached from the place before it, when it says. */
  reachedBy?: TravelMode | undefined
  /** The ride that reached its first place, when its times are known: see `TripRide`. */
  ride?: TripRide | undefined
}>

export type TripWaypoint = Readonly<{
  by?: TravelMode
  ride?: TripRide
  dateKey: string
  location: TripLocation
  /** `HH:mm` when the waypoint has its own timestamp. */
  time?: string
}>

export type TripStop<T extends TripMoment> = T & {
  /** Waypoints passed on the way from the previous stop to this one. */
  waypoints: TripWaypoint[]
}

export type Trip<T extends TripMoment> = TripDefinition &
  Readonly<{
    dayCount: number
    /** Kilometres driven; ferries and flights aren't counted. */
    drivingKm: number
    /** Hours of driving along cached routes; ferries and flights aren't counted. */
    drivingHours: number
    placeCount: number
    /** One leg between each pair of consecutive places in `path`. */
    legs: TripLeg[]
    /** Every place in visiting order: each stop's waypoints, then its locations. */
    path: TripLocation[]
    stops: TripStop<T>[]
    /** Waypoints after the last stop. */
    trailingWaypoints: TripWaypoint[]
  }>

const DATE_KEY_PATTERN = /^\d{4}-\d{2}-\d{2}$/
const TIMESTAMP_PATTERN = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2})?(?:Z|[+-]\d{2}:\d{2})$/
const TRIP_ID_PATTERN = /^[a-z0-9]+(?:-[a-z0-9]+)*$/
const COVER_PATTERN =
  /^\d{4}\/\d{2}\/\d{2}-\d{2}-[a-z0-9]+(?:-[a-z0-9]+)*\/[a-z0-9]+(?:-[a-z0-9]+)*\.[a-z0-9]+$/
const DAY_MS = 86_400_000

export function defineTrips<const T extends readonly TripDefinition[]>(trips: T) {
  const ids = new Set<string>()

  for (const trip of trips) {
    if (!TRIP_ID_PATTERN.test(trip.id)) {
      throw new Error(`Invalid trip id "${trip.id}".`)
    }

    if (ids.has(trip.id)) {
      throw new Error(`Duplicate trip id "${trip.id}".`)
    }

    ids.add(trip.id)

    if (!isDateKey(trip.start) || !isDateKey(trip.end) || trip.start > trip.end) {
      throw new RangeError(`Invalid date range for trip "${trip.id}".`)
    }

    for (const cover of trip.covers ?? []) {
      if (!COVER_PATTERN.test(cover)) {
        throw new Error(`Invalid cover "${cover}" in trip "${trip.id}".`)
      }
    }

    for (const leg of trip.straightLegs ?? []) {
      if (leg[0] === leg[1] || (leg[2] as TravelMode) === 'car' || !TRAVEL_MODES.includes(leg[2])) {
        throw new Error(`Invalid straight leg in trip "${trip.id}".`)
      }
    }

    for (const waypoint of trip.waypoints ?? []) {
      if (waypoint.by !== undefined && !TRAVEL_MODES.includes(waypoint.by)) {
        throw new Error(`Invalid way to waypoint "${waypoint.location}" in trip "${trip.id}".`)
      }
    }

    for (const [from, to] of trip.sameWayBack ?? []) {
      if (from === to) {
        throw new Error(`Invalid same-way-back leg in trip "${trip.id}".`)
      }
    }

    let previousAt: string | undefined

    for (const waypoint of trip.waypoints ?? []) {
      if (waypoint.at === undefined) {
        if (previousAt === undefined) {
          throw new Error(`The first waypoint of trip "${trip.id}" needs an "at" time.`)
        }

        continue
      }

      const dateKey = waypoint.at.slice(0, 10)
      const validAt =
        isDateKey(waypoint.at) ||
        (TIMESTAMP_PATTERN.test(waypoint.at) && !Number.isNaN(Date.parse(waypoint.at)))

      if (!validAt || dateKey < trip.start || dateKey > trip.end) {
        throw new RangeError(`Invalid waypoint time "${waypoint.at}" in trip "${trip.id}".`)
      }

      if (previousAt !== undefined && compareTimes(previousAt, waypoint.at) > 0) {
        throw new RangeError(`Waypoints of trip "${trip.id}" must be in time order.`)
      }

      previousAt = waypoint.at
    }
  }

  return trips
}

export type BuildTripOptions = {
  /** The place a location id names. */
  resolveLocation: (id: string) => TripLocation
  /**
   * Cached routes by `getLegKey`, `getTrainLegKey` or `getMetroLegKey`; a leg without one is
   * drawn straight.
   */
  routes?: Readonly<Record<string, TripRoute>> | undefined
}

/**
 * Collects the located moments inside a trip's date range and threads the trip's
 * waypoints between them by time. `moments` must be sorted oldest first.
 */
export function buildTrip<T extends TripMoment>(
  trip: TripDefinition,
  moments: readonly T[],
  { resolveLocation, routes = {} }: BuildTripOptions,
): Trip<T> {
  const waypoints: (TripWaypoint & { at: string; exactAt?: string })[] = []

  for (const waypoint of trip.waypoints ?? []) {
    const at = waypoint.at ?? waypoints.at(-1)!.at

    waypoints.push({
      at,
      ...(waypoint.at && waypoint.at.length > 10 ? { exactAt: waypoint.at } : {}),
      dateKey: at.slice(0, 10),
      location: resolveLocation(waypoint.location),
      ...(waypoint.by ? { by: waypoint.by } : {}),
      ...(waypoint.ride ? { ride: waypoint.ride } : {}),
      ...(waypoint.at && waypoint.at.length > 10 ? { time: waypoint.at.slice(11, 16) } : {}),
    })
  }

  let waypointIndex = 0
  const stops = moments
    .filter((moment) => moment.locations.length > 0 && isInTrip(trip, moment.occurredAt))
    .map((moment): TripStop<T> => {
      const before: TripWaypoint[] = []

      // On the same day, a waypoint comes before a Moment that has no time.
      while (
        waypointIndex < waypoints.length &&
        (moment.occurredAt.length <= 10
          ? waypoints[waypointIndex]!.at.slice(0, 10) <= moment.dateKey
          : compareTimes(waypoints[waypointIndex]!.at, moment.occurredAt) <= 0)
      ) {
        const { at: _at, exactAt: _exactAt, ...waypoint } = waypoints[waypointIndex]!
        before.push(waypoint)
        waypointIndex += 1
      }

      return { ...moment, waypoints: before }
    })
  const trailingWaypoints = waypoints
    .slice(waypointIndex)
    .map(({ at: _at, exactAt: _exactAt, ...waypoint }) => waypoint)
  // Each place in order with how it was reached and the ride that did, when its record
  // says, and when it was to the minute.
  // The stops' waypoints are `waypoints` in order, with the times their records had.
  let passed = 0
  const fromWaypoint = (waypoint: TripWaypoint): Reached => ({
    at: waypoints[passed++]!.exactAt,
    by: waypoint.by,
    location: waypoint.location,
    ride: waypoint.ride,
  })
  const reached: Reached[] = [
    ...stops.flatMap((stop) => [
      ...stop.waypoints.map(fromWaypoint),
      ...stop.locations.map((location, index) => ({
        at: stop.occurredAt.length > 10 ? stop.occurredAt : undefined,
        by: index === 0 ? stop.reachedBy : undefined,
        location,
        ride: index === 0 ? stop.ride : undefined,
      })),
    ]),
    ...trailingWaypoints.map(fromWaypoint),
  ]
  // What the record reached says, else the trip's note for the pair, else driven.
  const wayOf = (from: TripLocation, to: TripLocation, said: TravelMode | undefined) =>
    said ??
    (trip.straightLegs ?? []).find(
      ([first, second]) =>
        (first === from.id && second === to.id) || (first === to.id && second === from.id),
    )?.[2] ??
    'car'
  const lineOf = (
    from: TripLocation,
    to: TripLocation,
    by: TravelMode,
    via: readonly TripStation[] | undefined,
  ) =>
    by === 'plane'
      ? getGreatCircle(from, to)
      : [
          [from.longitude, from.latitude] as const,
          ...((by === 'train'
            ? routes[getTrainLegKey(from, to, via)]
            : by === 'metro'
              ? routes[getMetroLegKey(from, to)]
              : isRoadMode(by)
                ? routes[getLegKey(from, to)]
                : undefined
          )?.coordinates ?? []),
          [to.longitude, to.latitude] as const,
        ]
  const rides = getRides(reached, (from, to) =>
    lineOf(
      reached[from]!.location,
      reached[to]!.location,
      wayOf(reached[from]!.location, reached[to]!.location, reached[to]!.by),
      reached[to]!.ride?.via,
    ),
  )
  const path = reached.map(({ location }, index) => {
    const point = rides.points.get(index)

    return point ? { ...location, latitude: point[1], longitude: point[0] } : location
  })
  const legs = path.slice(1).map((to, index): TripLeg => {
    const from = path[index]!
    const piece = rides.pieces.get(index)

    if (piece) {
      const ride = { from: reached[piece.from]!.location, to: reached[piece.to]!.location }
      const by = wayOf(ride.from, ride.to, reached[piece.to]!.by)
      const distance = piece.line
        .slice(1)
        .reduce((total, point, at) => total + getDistanceKm(piece.line[at]!, point), 0)
      const via = by === 'train' ? reached[piece.to]!.ride?.via : undefined

      return {
        by,
        from,
        ride,
        route: { coordinates: piece.line, distance: distance * 1000 },
        to,
        ...(via ? { via } : {}),
      }
    }

    const by = wayOf(from, to, reached[index + 1]!.by)
    const via = by === 'train' ? reached[index + 1]!.ride?.via : undefined
    const retraced =
      isRoadMode(by) &&
      (trip.sameWayBack ?? []).some(([first, second]) => first === to.id && second === from.id)
    const outbound = retraced ? routes[getLegKey(to, from)] : undefined
    // A flight follows the great circle, worked out here: there's nothing to fetch.
    const route =
      by === 'plane'
        ? { coordinates: getGreatCircle(from, to), distance: getDistanceKm(from, to) * 1000 }
        : by === 'train'
          ? routes[getTrainLegKey(from, to, via)]
          : by === 'metro'
            ? routes[getMetroLegKey(from, to)]
            : !isRoadMode(by)
              ? undefined
              : outbound
                ? { ...outbound, coordinates: [...outbound.coordinates].reverse() }
                : retraced
                  ? undefined
                  : routes[getLegKey(from, to)]

    return {
      by,
      from,
      to,
      ...(retraced ? { retraced: true as const } : {}),
      ...(route ? { route } : {}),
      ...(via ? { via } : {}),
    }
  })
  // Only what was driven: road distance where a route is cached, otherwise as the
  // crow flies. Ferries, flights and trains aren't driving, so they'd only inflate it.
  const drivingKm = legs.reduce(
    (total, leg) =>
      leg.by !== 'car'
        ? total
        : total + (leg.route ? leg.route.distance / 1000 : getDistanceKm(leg.from, leg.to)),
    0,
  )

  return {
    ...trip,
    dayCount: getDayOffset(trip.start, trip.end) + 1,
    drivingKm: Math.round(drivingKm),
    drivingHours: Math.round(
      legs.reduce((total, leg) => total + (leg.by === 'car' ? (leg.route?.duration ?? 0) : 0), 0) /
        3600,
    ),
    legs,
    path,
    placeCount: new Set(path.map((location) => location.id)).size,
    stops,
    trailingWaypoints,
  }
}

type Reached = {
  /** When it was, to the minute; a day alone can't be told to be on board. */
  at?: string | undefined
  by?: TravelMode | undefined
  location: TripLocation
  ride?: TripRide | undefined
}

/**
 * The rides with records on board between their two places (see `TripRide`): where each of
 * those is drawn along the ride's line, by its index in `reached`, and the piece of the line
 * each leg of a ride takes, by the index of the place it leaves.
 */
function getRides(
  reached: readonly Reached[],
  lineOf: (from: number, to: number) => readonly Coordinates[],
) {
  const points = new Map<number, Coordinates>()
  const pieces = new Map<number, { from: number; line: Coordinates[]; to: number }>()
  const timeOf = (at: string | undefined) => (at === undefined ? Number.NaN : Date.parse(at))

  for (const [to, { at, ride }] of reached.entries()) {
    const start = timeOf(ride?.departs)
    const end = timeOf(ride?.arrives ?? at)

    if (!(end > start)) {
      continue
    }

    let from = to - 1
    const shares: number[] = []

    // Back from the place reached over what was recorded during the ride, to where it left.
    while (from >= 0 && !points.has(from)) {
      const time = timeOf(reached[from]!.at)

      // At the gate when it left or arrived is not on board.
      if (!(time > start && time < end)) {
        break
      }

      shares.unshift((time - start) / (end - start))
      from -= 1
    }

    if (from < 0 || shares.length === 0) {
      continue
    }

    const cut = cutLine(lineOf(from, to), shares)

    cut.points.forEach((point, index) => points.set(from + 1 + index, point))
    cut.pieces.forEach((line, index) => pieces.set(from + index, { from, line, to }))
  }

  return { pieces, points }
}

/** A point in a leg's key: its longitude and latitude to five places. */
function keyPoint(location: Readonly<{ latitude: number; longitude: number }>) {
  return `${location.longitude.toFixed(5)},${location.latitude.toFixed(5)}`
}

/** Identifies a leg by its end coordinates, so moving a place invalidates its route. */
export function getLegKey(from: MapLocation, to: MapLocation) {
  return `${keyPoint(from)};${keyPoint(to)}`
}

/**
 * Identifies a train leg's rail line, kept apart from a drive between the same places: its
 * ends, and the stations it called at between them, when its record says.
 */
export function getTrainLegKey(
  from: MapLocation,
  to: MapLocation,
  via: readonly TripStation[] = [],
) {
  return `train:${[from, ...via, to].map(keyPoint).join(';')}`
}

/** Identifies a metro leg's way along its tracks, kept apart as a train's is. */
export function getMetroLegKey(from: MapLocation, to: MapLocation) {
  return `metro:${getLegKey(from, to)}`
}

/** Identifies a day's weather at a place, to about 1 km. */
export function getWeatherKey(dateKey: string, location: MapLocation) {
  return `${dateKey};${location.longitude.toFixed(2)},${location.latitude.toFixed(2)}`
}

/** The place a trip day's weather is taken at: the first place of its first stop. */
export function getDayPlaces<T extends TripMoment>(trip: Trip<T>) {
  const places = new Map<string, TripLocation>()

  for (const stop of trip.stops) {
    if (!places.has(stop.dateKey)) {
      places.set(stop.dateKey, stop.locations[0]!)
    }
  }

  return places
}

export function getDayOffset(start: string, dateKey: string) {
  return Math.round(
    (Date.parse(`${dateKey}T00:00:00Z`) - Date.parse(`${start}T00:00:00Z`)) / DAY_MS,
  )
}

/**
 * Whether a record at `at`, a day or a time, falls in a trip: on its days, and not before it
 * began on its first nor after it ended on its last, where those are known to the minute.
 */
export function isInTrip(
  trip: Pick<TripDefinition, 'start' | 'end' | 'startAt' | 'endAt'>,
  at: string,
) {
  const day = at.slice(0, 10)

  if (day < trip.start || day > trip.end) {
    return false
  }

  if (at.length <= 10) {
    return true
  }

  if (trip.startAt && day === trip.start && Date.parse(at) < Date.parse(trip.startAt)) {
    return false
  }

  return !(trip.endAt && day === trip.end && Date.parse(at) > Date.parse(trip.endAt))
}

/**
 * The rides no trip draws. A record reached other than by car, from the record before it,
 * is a ride. When no one trip holds both records, the ride is its own short trip: the
 * record it left from, what was recorded on board (see `TripRide`), and the record it
 * reached. `records` are the placed records the map shows that happened, oldest first. Each
 * ride is ready for `buildTrip` and named after the record it reached.
 */
export function getLooseRides<T extends TripMoment & { uid: string }>(
  records: readonly T[],
  trips: readonly Pick<TripDefinition, 'start' | 'end' | 'startAt' | 'endAt'>[],
): { definition: TripDefinition; records: T[] }[] {
  const placed = records.filter((record) => record.locations.length > 0)
  const timeOf = (at: string | undefined) =>
    at === undefined || at.length <= 10 ? Number.NaN : Date.parse(at)

  return placed.flatMap((reached, index) => {
    if (!reached.reachedBy || reached.reachedBy === 'car') {
      return []
    }

    const start = timeOf(reached.ride?.departs)
    const end = timeOf(reached.ride?.arrives ?? reached.occurredAt)
    let from = index - 1

    // Back over what was recorded during the ride, to where it left.
    while (from >= 0 && end > start) {
      const time = timeOf(placed[from]!.occurredAt)

      if (!(time > start && time < end)) {
        break
      }

      from -= 1
    }

    const left = placed[from]

    if (
      !left ||
      trips.some((trip) => isInTrip(trip, left.occurredAt) && isInTrip(trip, reached.occurredAt))
    ) {
      return []
    }

    const ride = placed.slice(from, index + 1)

    return [
      {
        definition: {
          end: reached.dateKey,
          id: `ride-${reached.uid.toLowerCase()}`,
          start: left.dateKey,
          title: '',
        },
        // How the record it left from was reached is another ride's.
        records: [{ ...left, reachedBy: undefined, ride: undefined }, ...ride.slice(1)],
      },
    ]
  })
}

/** Orders dates and timestamps; a date sorts before any time on that day. */
function compareTimes(first: string, second: string) {
  const dateComparison = first.slice(0, 10).localeCompare(second.slice(0, 10))

  if (dateComparison !== 0 || first.length <= 10 || second.length <= 10) {
    return dateComparison || first.length - second.length
  }

  return Date.parse(first) - Date.parse(second)
}

function isDateKey(value: string) {
  return DATE_KEY_PATTERN.test(value) && !Number.isNaN(Date.parse(`${value}T00:00:00Z`))
}
