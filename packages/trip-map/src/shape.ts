import type { MapLocation } from './locations.ts'
import { type Messages, t, zhCN } from './messages.ts'
import { getRouteLine, simplifyLine } from './player/route.ts'
import type {
  MapStats,
  PlaceMarker,
  RideSummary,
  TripData,
  TripDataStop,
  TripDataWaypoint,
  TripImage,
  TripImageInput,
  TripCharging,
  TripDriving,
  TripSummary,
  TripWeather,
} from './player/types.ts'
import {
  getDayOffset,
  getDayPlaces,
  isRoadMode,
  type Trip,
  type TripLocation,
  type TripMoment,
  type TripStop,
  type TripWaypoint,
} from './trips.ts'
import { describeWeather, type DayWeather } from './weather.ts'

// Turns a built trip into what the player plays (`TripData`) and what the overview
// draws (`TripSummary`). The site adds what only it knows: each stop's photos, words
// and links, the cover photos, the music, the cached weather and what the car recorded.

/** A day's charging as the car recorded it: how many times and how much it took. */
export type DayCharging = {
  count: number
  energyKwh: number
}

/** A day's driving as the car recorded it. */
export type DayDriving = {
  distanceKm: number
  /** Hours at the wheel, when the car says. */
  hours?: number | undefined
}

/** What a site says about a stop beyond its places: its photos, words and where it lives. */
export type StopDetails = {
  /** The URL hash that opens the trip on this card, like `01-02-ferry-sunset`. */
  anchor: string
  /** Where the Moment itself can be read; none for a planned one, which has no day of its own. */
  href?: string | undefined
  images: TripImageInput[]
  text: string
  /** `HH:mm`, when the Moment has a time. */
  time?: string | undefined
  /** An embeddable video player's URL, played on the card instead of photos. */
  video?: string | undefined
}

export type ShapeTripOptions<T extends TripMoment> = {
  /** Photos for the intro and summary cards, best first. */
  covers: TripImageInput[]
  describeStop: (stop: TripStop<T>) => StopDetails
  /** For the weather labels; the Chinese defaults otherwise. */
  messages?: Messages
  /** The background music's URL. */
  music?: string | undefined
  /** A day's cached weather at a place (see `getWeatherKey`), when the site has it. */
  weather?: (dateKey: string, place: MapLocation) => DayWeather | undefined
  /** A day's driving as the car recorded it, when the site has it; days not driven are left out. */
  driving?: (dateKey: string) => DayDriving | undefined
  /** A day's charging as the car recorded it, when the site has it; days without one are left out. */
  charging?: (dateKey: string) => DayCharging | undefined
}

export function shapeTripData<T extends TripMoment>(
  trip: Trip<T>,
  options: ShapeTripOptions<T>,
): TripData {
  const messages = options.messages ?? zhCN
  // Each place where the route passes it, in `path` order: one recorded on board a ride
  // sits along the ride's line rather than where it names.
  let passed = 0
  const onRoute = (location: TripLocation) =>
    toTripPlace({ ...location, ...pick(trip.path[passed++]) })
  const onRouteWaypoint = (waypoint: TripWaypoint) =>
    toTripWaypoint(trip.start, {
      ...waypoint,
      location: { ...waypoint.location, ...pick(trip.path[passed++]) },
    })
  const stops = trip.stops.map((stop): TripDataStop => {
    const { images, time, video, ...details } = options.describeStop(stop)
    const waypoints = stop.waypoints.map(onRouteWaypoint)

    return {
      ...details,
      images: images.map(toTripImage),
      dateKey: stop.dateKey,
      day: getDayOffset(trip.start, stop.dateKey) + 1,
      places: stop.locations.map(onRoute),
      ...(time === undefined ? {} : { time }),
      ...(video === undefined ? {} : { video }),
      waypoints,
    }
  })
  const trailingWaypoints = trip.trailingWaypoints.map(onRouteWaypoint)

  return {
    covers: options.covers.map(toTripImage),
    dayCount: trip.dayCount,
    ...(options.driving ? { driving: getTripDriving(trip, options.driving, messages) } : {}),
    ...(options.charging ? { charging: getTripCharging(trip, options.charging, messages) } : {}),
    drivingHours: trip.drivingHours,
    drivingKm: trip.drivingKm,
    end: trip.end,
    id: trip.id,
    legs: trip.legs.map((leg) => ({ line: leg.route?.coordinates ?? null, mode: leg.by })),
    music: options.music,
    photoCount: stops.reduce((count, stop) => count + stop.images.length, 0),
    placeCount: trip.placeCount,
    start: trip.start,
    stops,
    title: trip.title,
    trailingWaypoints,
    weather: getTripWeather(trip, options.weather, messages),
  }
}

/** What the overview needs of a ride no trip draws, built as a trip of its own (see `getLooseRides`). */
export function getRideSummary(ride: Trip<TripMoment>): RideSummary {
  const { end, id, segments, start } = getTripSummary(ride)

  return { end, id, segments, start }
}

// The overview map draws every trip's whole route at once, so it gets a thinned copy:
// straying a couple hundred metres from the road only shows when zoomed in close.
const OVERVIEW_TOLERANCE = 0.002

/**
 * A trip's whole route as the map draws it, as fine as its legs' routes are: drives one after
 * another as one stretch, and each other leg a stretch of its own, drawn dashed.
 */
export function getTripSegments(trip: Trip<TripMoment>): TripSummary['segments'] {
  const points = trip.path.map((location) => ({
    coordinates: [location.longitude, location.latitude] as const,
  }))
  const legs = trip.legs.map((leg) => leg.route?.coordinates ?? null)
  // Consecutive drives make one stretch; each ferry or flight is a stretch of its own,
  // drawn dashed so it doesn't read as a road.
  const segments: { line: [number, number][]; straight: boolean }[] = []
  // A ferry or flight taken both ways is drawn once: two dashed lines on top of each
  // other drift out of step and read as a solid one.
  const straightLegs = new Set<string>()
  // Set after a leg is left out, so the drive after it starts a stretch of its own.
  let gap = false

  for (const [index, leg] of trip.legs.entries()) {
    const straight = !isRoadMode(leg.by)
    const line = getRouteLine(points, legs, index, index + 2)
    const last = segments.at(-1)

    if (straight) {
      const ends = [leg.from.id, leg.to.id].sort().join(' ')

      if (straightLegs.has(ends)) {
        gap = true
        continue
      }

      straightLegs.add(ends)
    }

    if (last && !last.straight && !straight && !gap) {
      last.line.push(...line.slice(1))
    } else {
      segments.push({ line, straight })
    }

    gap = false
  }

  if (segments.length === 0 && points.length > 0) {
    segments.push({ line: getRouteLine(points, legs, 0, points.length), straight: false })
  }

  return segments.map(({ line, straight }) => ({ line: tidyLine(line), straight }))
}

/** A line to about a metre, without the points a leg repeats where it meets its place. */
function tidyLine(line: readonly [number, number][]) {
  const rounded = line.map(
    ([longitude, latitude]) => [round(longitude, 5), round(latitude, 5)] as [number, number],
  )
  const tidy = rounded.filter(
    ([longitude, latitude], index) =>
      index === 0 || longitude !== rounded[index - 1]![0] || latitude !== rounded[index - 1]![1],
  )

  return tidy.length > 1 ? tidy : rounded
}

/** What the overview needs of every trip: its route to draw and click, and its name. */
export function getTripSummary(trip: Trip<TripMoment>): TripSummary {
  return {
    end: trip.end,
    id: trip.id,
    places: [...new Set(trip.stops.flatMap((stop) => stop.locations.map(({ id }) => id)))],
    segments: getTripSegments(trip).map(({ line, straight }) => ({
      line: simplifyLine(line, OVERVIEW_TOLERANCE).map(
        ([longitude, latitude]) => [round(longitude, 4), round(latitude, 4)] as [number, number],
      ),
      straight,
    })),
    start: trip.start,
    title: trip.title,
  }
}

function round(degrees: number, places: number) {
  return Number(degrees.toFixed(places))
}

/** Each trip day's weather, by day number; days without cached weather are left out. */
function getTripWeather(
  trip: Trip<TripMoment>,
  lookup: ShapeTripOptions<TripMoment>['weather'],
  messages: Messages,
) {
  const days: TripWeather = {}

  for (const [dateKey, place] of lookup ? getDayPlaces(trip) : []) {
    const day = lookup!(dateKey, place)
    const weather = day && describeWeather(day, messages)

    if (weather) {
      days[getDayOffset(trip.start, dateKey) + 1] = weather
    }
  }

  return days
}

/** Each trip day's driving as a label, by day number; days without a distance are left out. */
function getTripDriving(
  trip: Trip<TripMoment>,
  lookup: NonNullable<ShapeTripOptions<TripMoment>['driving']>,
  messages: Messages,
) {
  const days: TripDriving = {}
  const format = new Intl.NumberFormat(messages.locale, { maximumFractionDigits: 1 })

  for (let day = 1; day <= trip.dayCount; day += 1) {
    const driving = lookup(getDateKey(trip.start, day - 1))

    if (driving && driving.distanceKm > 0) {
      days[day] = t(messages, driving.hours ? 'drivingDayHoursLabel' : 'drivingDayLabel', {
        hours: format.format(driving.hours ?? 0),
        km: Math.round(driving.distanceKm).toLocaleString(messages.locale),
      })
    }
  }

  return days
}

/** Each trip day's charging as a label, by day number; days without a charge are left out. */
function getTripCharging(
  trip: Trip<TripMoment>,
  lookup: NonNullable<ShapeTripOptions<TripMoment>['charging']>,
  messages: Messages,
) {
  const days: TripCharging = {}
  const format = new Intl.NumberFormat(messages.locale, { maximumFractionDigits: 1 })

  for (let day = 1; day <= trip.dayCount; day += 1) {
    const charging = lookup(getDateKey(trip.start, day - 1))

    if (charging && charging.count > 0) {
      days[day] = t(messages, 'chargingDayLabel', {
        count: charging.count,
        kwh: format.format(charging.energyKwh),
      })
    }
  }

  return days
}

function getDateKey(start: string, offset: number) {
  return new Date(Date.parse(`${start}T00:00:00Z`) + offset * 86_400_000).toISOString().slice(0, 10)
}

/** Fills in what a site left out of an image: one source for every width, itself as its thumbnail. */
export function toTripImage(image: TripImageInput): TripImage {
  return {
    alt: image.alt ?? '',
    height: image.height,
    src: image.src,
    srcset: image.srcset ?? `${image.src} ${image.width}w`,
    thumbnail: image.thumbnail ?? image.src,
    ...(image.video ? { video: image.video } : {}),
    width: image.width,
  }
}

/** A place and its posts, as `groupMomentsByLocation` groups them. */
export type PlaceGroup = Readonly<{
  id: string
  firstYear: number
  location: MapLocation
  moments: readonly Readonly<{ dateKey: string }>[]
}>

/**
 * The places for the map page, from `groupMomentsByLocation`'s groups: each with its
 * posts counted and coloured by the year it was last visited (see `createYearPalette`).
 */
export function getPlaceMarkers(
  groups: readonly PlaceGroup[],
  yearColor: (year: number) => string,
): PlaceMarker[] {
  return groups.map((group) => {
    // Newest first, for narrowing the map to a month and counting it then.
    const months = new Map<string, number>()

    for (const moment of group.moments) {
      const month = moment.dateKey.slice(0, 7)
      months.set(month, (months.get(month) ?? 0) + 1)
    }

    const sorted = [...months].sort(([first], [second]) => second.localeCompare(first))

    return {
      color: yearColor(group.firstYear),
      count: group.moments.length,
      id: group.id,
      firstYear: group.firstYear,
      latitude: group.location.latitude,
      longitude: group.location.longitude,
      name: group.location.name,
      months: sorted.map(([month]) => month),
      monthCounts: sorted.map(([, count]) => count),
      // Newest first, for the drawer's line of totals.
      years: [...new Set(group.moments.map((moment) => getYear(moment.dateKey)))].sort(
        (first, second) => second - first,
      ),
    }
  })
}

/** The totals a screenshot of the map puts in its header. */
export function getMapStats(
  groups: readonly PlaceGroup[],
  trips: readonly Readonly<{ drivingKm: number }>[],
): MapStats {
  const moments = new Set(groups.flatMap((group) => group.moments))
  const years = [...moments].map((moment) => getYear(moment.dateKey))

  return {
    drivingKm: trips.reduce((total, trip) => total + trip.drivingKm, 0),
    firstYear: years.length > 0 ? Math.min(...years) : 0,
    lastYear: years.length > 0 ? Math.max(...years) : 0,
    moments: moments.size,
    places: groups.length,
    trips: trips.length,
  }
}

function getYear(dateKey: string) {
  return Number(dateKey.slice(0, 4))
}

/** A place's coordinates alone, if it has one. */
function pick(location: MapLocation | undefined) {
  return location ? { latitude: location.latitude, longitude: location.longitude } : {}
}

function toTripPlace(location: MapLocation) {
  return { latitude: location.latitude, longitude: location.longitude, name: location.name }
}

function toTripWaypoint(start: string, waypoint: TripWaypoint): TripDataWaypoint {
  return {
    ...toTripPlace(waypoint.location),
    dateKey: waypoint.dateKey,
    day: getDayOffset(start, waypoint.dateKey) + 1,
    time: waypoint.time,
  }
}
