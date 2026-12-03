import {
  buildTrip,
  compareMoments,
  getLocation,
  getLooseRides,
  groupMomentsByLocation,
  isInTrip,
  type MapLocation,
  type TravelMode,
  type TripRoute,
} from '@hyoban/trip-map'
import type { CollectionEntry } from 'astro:content'
import { getCollection } from 'astro:content'
import { getAssetUrl, getFrameSources, getResizedSources } from '@/asset-url'
import { locations, type LocationId } from '@/data/locations'
import {
  isMomentShown,
  travelModeOf,
  type MomentCost,
  type MomentFood,
  type MomentMedia,
  type PublishedImage,
  type PublishedVideo,
  type Way,
} from '@hyoban/data-spec'
import { trips } from '@/data/trips'
import { readBills, readCheckins, readRides, readRoutes, type RecordRide } from '@/data/store'
import {
  getTripOdometer,
  getVehicleCharges,
  getVehicleDays,
  getVehicleSpan,
  readVehicleMonths,
} from '@/data/vehicle'
import {
  TRIP_CATEGORIES,
  getCostBreakdown,
  getExpensesBetween,
  readVehicleExpenses,
} from '@/data/vehicle-costs'

const calendarDateFormatter = new Intl.DateTimeFormat('en-CA', {
  day: '2-digit',
  month: '2-digit',
  timeZone: 'Asia/Singapore',
  year: 'numeric',
})

type MomentEntry = CollectionEntry<'moments'>

type RemoteImage = {
  height: number
  sources: {
    src: string
    width: number
  }[]
  src: string
  width: number
}

export type ResolvedMomentMedia = {
  alt: string
  /** Kept for the record rather than worth showing off; see getShowcaseMedia. */
  utility?: true
  uid: string
} & (
  | { src: RemoteImage; type: 'live-photo'; video: { src: string; contentType: string } }
  | { src: RemoteImage; type: 'image' }
  | { contentType: string; poster?: RemoteImage; src: string; type: 'video' }
)

export type Moment = {
  /** What it cost, when the record says. */
  cost?: MomentCost
  dateKey: string
  /** What was eaten, when the record says. */
  food?: MomentFood
  /** Its uid in lowercase, as its page (`/m/<id>/`), its anchors and its R2 directory name it. */
  id: string
  /** Its place, one at most; empty when the Moment has no location. */
  locations: ResolvedMomentLocation[]
  media: ResolvedMomentMedia[]
  occurredAt: string
  /** When it ended, for one that lasted. */
  endedAt?: string
  occurredLabel?: string
  /** Where it sits among its day's Moments when times don't say (see `compareMoments`). */
  order?: number
  /** Written into a plan rather than lived, drawn as planned wherever it shows. */
  planned?: true
  /** A planned one its owner settled: its dashed line drawn whole, a lock before 计划. */
  locked?: true
  /** How it was reached from the place before it, when it says: its leg on the trip's map. */
  reachedBy?: TravelMode
  /** How it was reached from the record before it, when not by road or the record says by what. */
  ride?: RecordRide
  text: string
  /** The record's ULID, as trips' covers name it. */
  uid: string
}

/** A check-in the public sees, as the map dots it at its place beside the Moments there. */
export type MapCheckin = {
  dateKey: string
  /** The venue's other name, often the local one. */
  alias?: string
  /** Its uid in lowercase. */
  id: string
  /** Its place, the one it was at. */
  locations: [ResolvedMomentLocation]
  occurredAt: string
  /** When the stay it was kept from ended. */
  endedAt?: string
  occurredLabel?: string
  order?: number
  /** Settled by its owner: a lock before its time. */
  locked?: true
  /** Written into a plan rather than lived: shown on the map and in its trip alone. */
  planned?: true
  /** How it was reached from the place before it, when it says. */
  reachedBy?: TravelMode
  /** How it was reached from the record before it, when not by road or the record says by what. */
  ride?: RecordRide
  uid: string
  venue: string
}

/** What the map dots at a place: its Moments and its check-ins. */
export type MapRecord = Moment | MapCheckin

export function isMapCheckin(record: MapRecord): record is MapCheckin {
  return 'venue' in record
}

export type ResolvedMomentLocation = MapLocation & {
  id: LocationId
}

let mapMomentsPromise: Promise<Moment[]> | undefined
let momentsPromise: Promise<Moment[]> | undefined

/**
 * Every Moment the public sees, planned ones too, oldest first: only the map and trips'
 * own pages (their player, sidebar and list) use these, as a plan shows only there.
 */
export function getMapMoments() {
  mapMomentsPromise ??= loadMoments()
  return mapMomentsPromise
}

/**
 * The Moments that happened, oldest first: none planned, and none in a planned trip's time.
 * The calendar, reviews, search, stats and share cards count these alone.
 */
export function getMoments() {
  momentsPromise ??= getMapMoments().then((moments) => moments.filter(isLived))
  return momentsPromise
}

/** Not written into a plan, nor in the time of a trip not yet taken. */
export function isLived(record: Pick<Moment, 'occurredAt' | 'planned'>) {
  return !record.planned && !trips.some((trip) => trip.planned && isInTrip(trip, record.occurredAt))
}

export function getActiveDateKeys(moments: readonly Pick<MapRecord, 'dateKey'>[]) {
  return [...new Set(moments.map((moment) => moment.dateKey))]
}

export function getArchiveMonthKeys(moments: Moment[]) {
  const activeDates = getActiveDateKeys(moments)

  if (activeDates.length === 0) {
    return []
  }

  const [startYear, startMonth] = parseMonthKey(activeDates[0]!)
  const [endYear, endMonth] = parseMonthKey(activeDates.at(-1)!)
  const months = []
  let year = startYear
  let month = startMonth

  while (year < endYear || (year === endYear && month <= endMonth)) {
    months.push(`${year}-${String(month).padStart(2, '0')}`)
    month += 1

    if (month === 13) {
      month = 1
      year += 1
    }
  }

  return months
}

let checkins: MapCheckin[] | undefined
let rides: Map<string, RecordRide> | undefined

/** The ride [uid] was reached by, as a field to spread into its record. */
function rideField(uid: string) {
  rides ??= readRides()
  const ride = rides.get(uid)
  return ride ? { ride } : {}
}

/** The check-ins the public sees, oldest first. */
export function getCheckins() {
  checkins ??= readCheckins()
    .map((checkin): MapCheckin => {
      const locationId = checkin.place as LocationId

      return {
        dateKey: checkin.at.slice(0, 10),
        ...(checkin.alias ? { alias: checkin.alias } : {}),
        id: checkin.uid.toLowerCase(),
        locations: [{ id: locationId, ...getLocation(locations, locationId) }],
        occurredAt: checkin.at,
        ...(checkin.end ? { endedAt: checkin.end } : {}),
        ...(checkin.at.length > 10 ? { occurredLabel: checkin.at.slice(11, 16) } : {}),
        ...(checkin.order === undefined ? {} : { order: checkin.order }),
        ...(checkin.locked ? { locked: true as const } : {}),
        ...(checkin.planned ? { planned: true as const } : {}),
        ...(checkin.reachedBy ? { reachedBy: travelModeOf(checkin.reachedBy as Way) } : {}),
        ...rideField(checkin.uid),
        uid: checkin.uid,
        venue: checkin.venue,
      }
    })
    .sort(compareMoments)
  return checkins
}

/** A bill the public sees, as a trip's sidebar lists it among its Moments. */
export type PublicBill = {
  amount: number
  category?: string
  currency: string
  dateKey: string
  /** Its uid in lowercase. */
  id: string
  kind: 'expense' | 'income'
  /** Where it was paid, when the ledger says and the site has the place. */
  locations: ResolvedMomentLocation[]
  occurredAt: string
  /** When what it paid for ended (a parking, a stay, a ride). */
  endedAt?: string
  occurredLabel?: string
  /** What its public refunds brought back of an expense; it cost `amount` less this. */
  refunded?: number
  uid: string
}

let bills: PublicBill[] | undefined

/** The bills the public sees, oldest first. */
export function getBills() {
  bills ??= readBills()
    .map((bill): PublicBill => ({
      amount: bill.amount,
      ...(bill.category ? { category: bill.category } : {}),
      currency: bill.currency,
      dateKey: bill.at.slice(0, 10),
      id: bill.uid.toLowerCase(),
      kind: bill.kind === 'income' ? 'income' : 'expense',
      // Its place, when the site has it: a bill names one the phone may keep to itself.
      locations:
        bill.place && bill.place in locations
          ? [{ id: bill.place as LocationId, ...getLocation(locations, bill.place) }]
          : [],
      occurredAt: bill.at,
      ...(bill.end ? { endedAt: bill.end } : {}),
      ...(bill.at.length > 10 ? { occurredLabel: bill.at.slice(11, 16) } : {}),
      ...(bill.kind === 'expense' && bill.refunded ? { refunded: bill.refunded } : {}),
      uid: bill.uid,
    }))
    .sort(compareMoments)
  return bills
}

/** The places of the check-ins in a trip's time, as its Moments' places are its own. */
export function getTripCheckinPlaces(trip: Parameters<typeof isInTrip>[0]) {
  return getCheckins()
    .filter((checkin) => isInTrip(trip, checkin.occurredAt))
    .flatMap((checkin) => checkin.locations.map(({ id }) => id))
}

/** The Moments and check-ins together, oldest first, as the map lists them alike. */
export function getMapRecords(moments: Moment[]): MapRecord[] {
  return [...moments, ...getCheckins()].sort(compareMoments)
}

/** The places on the map, each with its Moments and the check-ins there, newest first. */
export function getMappedLocationGroups(moments: Moment[]) {
  return groupMomentsByLocation<MapRecord>(locations, [...moments, ...getCheckins()])
}

/** The months the map can be narrowed to, `2025-06`: those with Moments or check-ins, in its years. */
export function getMapMonthKeys(moments: Moment[]) {
  const years = new Set(getMapYears(moments))
  const monthKeys = new Set(
    getActiveDateKeys([...moments, ...getCheckins()]).map((dateKey) => dateKey.slice(0, 7)),
  )

  return [...monthKeys].filter((key) => years.has(Number.parseInt(key.slice(0, 4), 10)))
}

/** The years the map can be narrowed to: those with Moments at a place on it, oldest first. */
export function getMapYears(moments: Moment[]) {
  const years = getMappedLocationGroups(moments).flatMap((group) =>
    group.moments.map((moment) => Number.parseInt(moment.dateKey.slice(0, 4), 10)),
  )

  return [...new Set(years)].sort((first, second) => first - second)
}

/** One static path per trip, for the /trip/<id>/ page and the files beside it. */
export async function getTripPaths() {
  return getTrips(await getMapMoments()).map((trip) => ({
    params: { id: trip.id },
    props: { trip },
  }))
}

export type TripPathProps = Awaited<ReturnType<typeof getTripPaths>>[number]['props']

/** The same pages by a trip's year and the rest of its id: /trip/2026/yunnan/. */
export async function getNestedTripPaths() {
  return (await getTripPaths()).flatMap(({ props }) => {
    const [, year, slug] = props.trip.id.match(/^(\d{4})-(.+)$/) ?? []
    return year && slug ? [{ params: { slug, year }, props }] : []
  })
}

/** A trip with its Moments and route, as `getTrips` builds it. */
export type MomentTrip = ReturnType<typeof getTrips>[number]

/** The legs' routes the API fetched, read once; the spec's optional `duration` is only ever left out. */
const tripRoutes = readRoutes() as Readonly<Record<string, TripRoute>>

const vehicleMonths = readVehicleMonths()
const vehicleDays = getVehicleDays(vehicleMonths)
const vehicleCharges = getVehicleCharges(vehicleMonths)
const vehicleSpan = getVehicleSpan(vehicleMonths, vehicleDays)
const vehicleExpenses = readVehicleExpenses()

/** A day the car moved, from its statistics: how far, how long it drove and the energy it used. */
export type CarDay = {
  date: string
  distanceMeters: number
  durationSeconds?: number
  energyWh?: number
}

/** The days the car moved, oldest first; a day only parked, using energy standing, isn't one. */
export function getCarDays(): CarDay[] {
  return vehicleMonths
    .flatMap((month) => month.days ?? [])
    .flatMap(({ date, distanceMeters, durationSeconds, energyWh }) =>
      distanceMeters === undefined || distanceMeters <= 0
        ? []
        : [
            {
              date,
              distanceMeters,
              ...(durationSeconds === undefined ? {} : { durationSeconds }),
              ...(energyWh === undefined ? {} : { energyWh }),
            },
          ],
    )
    .sort((first, second) => first.date.localeCompare(second.date))
}

/** The car's charging sessions, oldest first. */
export function getCarCharges() {
  return vehicleCharges
}

/**
 * A trip's days as the car recorded them, when the car drove all of it (getTripOdometer):
 * its distance and hours then come from the odometer rather than the routes, which miss
 * the detours, the driving around town and the wrong turns.
 */
export function getMomentTripOdometer(trip: Parameters<typeof getTripOdometer>[0]) {
  return getTripOdometer(trip, vehicleDays, vehicleSpan, vehicleCharges)
}

/**
 * What a trip spent on the road, tolls, charging and parking, given its odometer: only a
 * trip the car drove all of has one, since on a trip by plane or train the ledger's days
 * are the car's at home, not the trip's.
 */
export function getMomentTripCosts(
  trip: { start: string; end: string },
  odometer: NonNullable<ReturnType<typeof getMomentTripOdometer>>,
) {
  const costs = getCostBreakdown(
    getExpensesBetween(vehicleExpenses, trip.start, trip.end),
    TRIP_CATEGORIES,
  )
  return costs.total > 0 ? { ...costs, distanceMeters: odometer.distanceMeters } : undefined
}

export function getTrips(moments: Moment[]) {
  return trips
    .map((trip) => {
      const routed = buildTrip(trip, moments, {
        resolveLocation: (id) => ({ id, ...getLocation(locations, id as LocationId) }),
        routes: tripRoutes,
      })
      // Its places are its check-ins' as much as its Moments'.
      const built = {
        ...routed,
        placeCount: new Set([
          ...routed.path.map((location) => location.id),
          ...getTripCheckinPlaces(routed),
        ]).size,
      }
      const odometer = getMomentTripOdometer(built)

      return odometer
        ? {
            ...built,
            drivingHours: Math.round(odometer.durationSeconds / 3600),
            drivingKm: Math.round(odometer.distanceMeters / 1000),
          }
        : built
    })
    .filter((trip) => trip.stops.length > 0)
}

/**
 * The rides no trip draws, each built as a trip of its own (see `getLooseRides`): from the
 * Moments and check-ins that happened, as the map shows them.
 */
export function getLooseRideTrips(moments: Moment[]) {
  return getLooseRides(getMapRecords(moments).filter(isLived), trips).map((ride) =>
    buildTrip(ride.definition, ride.records, {
      resolveLocation: (id) => ({ id, ...getLocation(locations, id as LocationId) }),
      routes: tripRoutes,
    }),
  )
}

/** The trips taken, none planned: what reviews and the calendar count. */
export function getLivedTrips(moments: Moment[]) {
  return getTrips(moments).filter((trip) => !trip.planned)
}

export function getCalendarDateKey(date: Date) {
  const parts = Object.fromEntries(
    calendarDateFormatter.formatToParts(date).map((part) => [part.type, part.value]),
  ) as Record<'day' | 'month' | 'year', string>

  return `${parts.year}-${parts.month}-${parts.day}`
}

export function getMomentPath(dateKey: string) {
  return `/calendar/${dateKey.replaceAll('-', '/')}/`
}

/**
 * A Moment's own page, to share: its day in the calendar with it marked, at an address
 * named by its uid alone, so it stays the same whatever day, place or words it moves to.
 */
export function getMomentPagePath(moment: Pick<Moment, 'id'>) {
  return `/m/${moment.id}/`
}

/**
 * Whether the build draws each Moment's share card. Fetching every photo and font subset
 * makes a build minutes longer, so only CI's builds (Cloudflare's and the checks') draw
 * them; elsewhere a Moment's page shares the site's card.
 */
export const MOMENT_OG_IMAGES = Boolean(process.env.CI)

/** One static path per Moment, for /m/<id>/ and its share card. */
export async function getMomentPagePaths() {
  return (await getMoments()).map((moment) => ({ params: { id: moment.id }, props: { moment } }))
}

export type MomentPagePathProps = Awaited<ReturnType<typeof getMomentPagePaths>>[number]['props']

const segmenter = new Intl.Segmenter('zh-CN')
const toCharacters = (text: string) =>
  Array.from(segmenter.segment(text), (segment) => segment.segment)
const SENTENCE_ENDS = new Set(['。', '！', '？', '!', '?'])
const CLAUSE_ENDS = new Set(['，', '、', '；', '：', ',', ';'])

/** The Moment's words on one line. */
function getMomentText(moment: Moment) {
  return moment.text.replace(/\s+/g, ' ').trim()
}

/** The Moment's words on one line, cut to `length` characters, for share cards. */
export function getMomentExcerpt(moment: Moment, length: number) {
  const text = getMomentText(moment)
  const characters = toCharacters(text)
  return characters.length > length ? `${characters.slice(0, length - 1).join('')}…` : text
}

/**
 * `text` cut to `length` characters at the end of its last sentence that fits, when one
 * ends past half of it; with an ellipsis where none does.
 */
export function truncateAtSentence(text: string, length: number) {
  const characters = toCharacters(text)
  if (characters.length <= length) return text
  for (let index = length - 1; index >= length / 2; index--) {
    if (SENTENCE_ENDS.has(characters[index]!)) return characters.slice(0, index + 1).join('')
  }
  return `${characters.slice(0, length - 1).join('')}…`
}

/** A day's words for its description: its first Moment's with any, cut at a sentence. */
export function getMomentsSummary(moments: Moment[], length: number) {
  const text = moments.map(getMomentText).find(Boolean)
  return text && truncateAtSentence(text, length)
}

/**
 * A Moment's words as a page title and the rest: its first line when that is a short
 * headline, `极氪 007gt 终于要提车了`; its first sentence when that is short; its first
 * `length` characters otherwise, the rest carrying on after an ellipsis. None without words.
 */
export function getMomentHeadline(moment: Moment, length = 30) {
  const lines = moment.text
    .split(/\n+/)
    .map((line) => line.replace(/\s+/g, ' ').trim())
    .filter(Boolean)
  if (lines.length === 0) return undefined
  if (lines.length > 1 && toCharacters(lines[0]!).length <= length) {
    return { headline: lines[0]!, rest: lines.slice(1).join(' ') }
  }
  const characters = toCharacters(lines.join(' '))
  let end = characters.findIndex((character) => SENTENCE_ENDS.has(character))
  if (end >= 0 && end < length) {
    while (SENTENCE_ENDS.has(characters[end + 1]!)) end++
    return {
      // A title doesn't end with a full stop; it keeps a question or an exclamation.
      headline: characters
        .slice(0, end + 1)
        .join('')
        .replace(/。$/, ''),
      rest: characters
        .slice(end + 1)
        .join('')
        .trim(),
    }
  }
  if (characters.length <= length) return { headline: characters.join(''), rest: '' }
  // A long first sentence is cut at its last pause that fits, not inside a word.
  let cut = length - 1
  for (let index = length - 2; index >= length / 2; index--) {
    if (CLAUSE_ENDS.has(characters[index]!)) {
      cut = index
      break
    }
  }
  const pause = CLAUSE_ENDS.has(characters[cut]!)
  return {
    headline: `${characters.slice(0, cut).join('')}…`,
    rest: `…${characters
      .slice(pause ? cut + 1 : cut)
      .join('')
      .trim()}`,
  }
}

/** When and where, as a Moment's page and share card show it: `2023 年 12 月 13 日 08:45 上海`. */
export function getMomentDateLabel(moment: Moment) {
  const [year, month, day] = moment.dateKey.split('-').map(Number)
  const date = `${year} 年 ${month} 月 ${day} 日${moment.occurredLabel ? ` ${moment.occurredLabel}` : ''}`
  return [date, ...moment.locations.map((location) => location.name)].join(' ')
}

export function getMonthPath(monthKey: string) {
  return `/calendar/${monthKey.replace('-', '/')}/`
}

async function loadMoments() {
  const entries = await getCollection('moments', ({ data }) => isMomentShown(data))

  return entries.flatMap((entry) => resolveMoment(entry) ?? []).sort(compareMoments)
}

/** A record as the pages use it; a draft that isn't published yet is left out with a warning. */
function resolveMoment(entry: MomentEntry): Moment | undefined {
  const record = entry.data

  if (!record.published) {
    console.warn(`Skipping unpublished Moment ${record.uid} (${record.occurredAt}).`)
    return undefined
  }

  const dateKey = record.occurredAt.slice(0, 10)
  const moment: Moment = {
    dateKey,
    ...(record.cost ? { cost: record.cost } : {}),
    ...(record.food ? { food: record.food } : {}),
    id: record.uid.toLowerCase(),
    locations: record.places.map((id) => {
      const locationId = id as LocationId
      return { id: locationId, ...getLocation(locations, locationId) }
    }),
    media: record.media.map((media) => resolveMedia(record.uid, media)),
    occurredAt: record.occurredAt,
    ...(record.end ? { endedAt: record.end } : {}),
    ...(record.order === undefined ? {} : { order: record.order }),
    ...(record.planned ? { planned: true as const } : {}),
    ...(record.planned && record.locked ? { locked: true as const } : {}),
    ...(record.reachedBy ? { reachedBy: travelModeOf(record.reachedBy) } : {}),
    ...rideField(record.uid),
    text: record.text,
    uid: record.uid,
  }

  if (record.occurredAt.length > 10) {
    moment.occurredLabel = record.occurredAt.slice(11, 16)
  }

  return moment
}

function resolveMedia(momentUid: string, media: MomentMedia): ResolvedMomentMedia {
  if (!media.published) {
    throw new Error(`Published Moment ${momentUid} has unpublished media ${media.uid}.`)
  }

  const utility = media.utility ? { utility: true as const } : {}

  switch (media.type) {
    case 'image':
      return {
        alt: media.alt,
        ...utility,
        src: resolveRemoteImage(media.published),
        type: 'image',
        uid: media.uid,
      }
    case 'live-photo': {
      const { video, ...still } = media.published

      return {
        alt: media.alt,
        ...utility,
        src: resolveRemoteImage(still),
        type: 'live-photo',
        uid: media.uid,
        video: { src: getAssetUrl(video.key), contentType: video.contentType },
      }
    }
    case 'video': {
      const { poster, ...video } = media.published

      return {
        alt: media.alt,
        ...utility,
        contentType: video.contentType,
        src: getAssetUrl(video.key),
        type: 'video',
        uid: media.uid,
        ...(poster
          ? { poster: resolveRemoteImage(poster) }
          : video.original && media.width && media.height
            ? { poster: resolveFrame(video.key, media.width, media.height) }
            : {}),
      }
    }
  }
}

/** A kept video's first frame as its poster, the largest size standing in for the whole. */
function resolveFrame(key: string, width: number, height: number): RemoteImage {
  const sources = getFrameSources(key, width)

  return { height, sources, src: sources.at(-1)!.src, width }
}

/**
 * An image's sources for `srcset`: its variants, and the original when it isn't
 * oversized; or, for an original the API kept, its sizes from Cloudflare Images, the
 * largest of them standing in for the original.
 */
function resolveRemoteImage(image: PublishedImage): RemoteImage {
  if (image.original) {
    const sources = getResizedSources(image)

    return { height: image.height, sources, src: sources.at(-1)!.src, width: image.width }
  }

  const sources = [
    ...image.variants.map((variant) => ({ src: getAssetUrl(variant.key), width: variant.width })),
    ...(image.width <= 1920 ? [{ src: getAssetUrl(image.key), width: image.width }] : []),
  ]
    .sort((first, second) => first.width - second.width)
    .filter((source, index, items) => index === 0 || source.width !== items[index - 1]!.width)

  return {
    height: image.height,
    sources,
    src: getAssetUrl(image.key),
    width: image.width,
  }
}

function parseMonthKey(key: string): [number, number] {
  const year = Number.parseInt(key.slice(0, 4), 10)
  const month = Number.parseInt(key.slice(5, 7), 10)

  if (!Number.isInteger(year) || !Number.isInteger(month)) {
    throw new Error(`Invalid month key: ${key}`)
  }

  return [year, month]
}

export type { PublishedVideo }
