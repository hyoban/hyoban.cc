import { z } from 'zod'

import type { MomentRecord, TripRecord } from './legacy.ts'
import { momentMediaSchema } from './media.ts'
import {
  count,
  currency,
  dateKey,
  foodVerdictSchema,
  id,
  occurredAt,
  price,
  timestamp,
  ulid,
  way,
} from './primitives.ts'
import type { TableName } from './tables.ts'
import { vehicleSourceSchema } from './vehicle.ts'

// The second shape of the data: every record is a moment and an optional point (an Entry),
// whatever it holds is a part a plugin defines (words, photos, a meal, a bill, a charge), a
// trip is a Collection that takes the entries in its span, and the footprints are tracks,
// some spans of which can be made public. Each of these is public or private, inherited
// from what holds it. Unknown parts and fields travel through untouched, like the rest of
// the spec; a new plugin is a new optional part and needs no new SCHEMA_VERSION. Amounts
// without a `currency` are in yuan, and the other units are those `./primitives.ts` gives.

/**
 * Who sees something. Only `public` and `private` for now; it is to widen to `followers`, a
 * `{ circle }` or `{ people }` when homes connect, with the same inheritance.
 */
export const audienceSchema = z.enum(['public', 'private'])
export type Audience = z.output<typeof audienceSchema>

/** Where something happened, and how that is known. */
export const entryPointSchema = z.looseObject({
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
  /** Metres. */
  accuracy: z.number().nonnegative().optional(),
  from: z.enum(['photo', 'track', 'device', 'manual', 'place']),
})

/**
 * What every part carries: the plugin's `version` it was written at, and who sees it when not
 * its entry's say. Every plugin is at 1; a part changed in any way but adding an optional
 * field moves it, so a reader can tell a part it can't read, as `SCHEMA_VERSION` does a record.
 */
const partBase = {
  v: count,
  visibility: audienceSchema.optional(),
}

export const textPartSchema = z.looseObject({
  ...partBase,
  /** The words as written, with their line breaks; never changed. */
  text: z.string(),
})

export const mediaPartSchema = z.looseObject({
  ...partBase,
  items: z
    .array(
      // Each photo has its own point, as a day's photos are taken in several places.
      z.intersection(momentMediaSchema, z.looseObject({ point: entryPointSchema.optional() })),
    )
    .refine(
      (items) => new Set(items.map((item) => item.uid)).size === items.length,
      'Duplicate media uid.',
    ),
})

/**
 * A meal as it was kept before it became a `cost` of the kind `food`: read as that cost until
 * `vp run data:costs` moves it (`foodToCost`).
 */
export const foodPartSchema = z.looseObject({
  ...partBase,
  dishes: z.array(z.string().min(1)).default([]),
  verdict: foodVerdictSchema.optional(),
  cost: price.optional(),
  people: count.optional(),
})

/**
 * What a Moment cost, of its own, so a private bill still leaves it public: a meal (`kind`
 * `food`) or anything else; what it went on, as a meal names its dishes; how it was; the amount
 * all told, when it is known, and how many it was for.
 */
export const costPartSchema = z.looseObject({
  ...partBase,
  /** `food` for a meal; none for anything else. */
  kind: z.string().min(1).optional(),
  /** What it went on, like 门票 or 打车, or for a meal the dishes and drinks, like 沙茶面. */
  items: z.array(z.string().min(1)).default([]),
  /** How it was: for a meal 好吃, 一般 or 踩雷, else 值, 一般 or 不值. */
  verdict: foodVerdictSchema.optional(),
  /** In the currency's unit, as `12.5`. */
  amount: price.optional(),
  currency: currency.optional(),
  people: count.optional(),
})

export type CostPart = z.output<typeof costPartSchema>

/** A meal kept as a `food` part, as the cost it now is: its dishes, verdict, cost and people, and who saw it. */
export function foodToCost(food: z.output<typeof foodPartSchema>): CostPart {
  const { v: _v, dishes, cost, ...rest } = food
  return {
    v: 1,
    kind: 'food',
    items: dishes,
    ...rest,
    ...(cost === undefined ? {} : { amount: cost }),
  } as CostPart
}

/**
 * A bill from the ledger. Only `kind`, `amount`, `currency`, `category`, `note`, `refunded`,
 * `spreadFrom` and `spreadTo` leave the phone, and the site leaves the note out (`readBills` in
 * apps/web).
 */
export const billPartSchema = z.looseObject({
  ...partBase,
  kind: z.enum(['expense', 'income', 'transfer']).default('expense'),
  /** In the currency's unit, as `12.5`. */
  amount: price,
  currency,
  /** The category as shown, `餐饮 › 零食`. */
  category: z.string().optional(),
  note: z.string().optional(),
  /**
   * What of an expense its public refunds brought back, in the same unit; `amount` stays what was
   * paid, and what it cost is `amount` less this, wherever it is counted.
   */
  refunded: price.optional(),
  /**
   * The first and last day an expense is for (分摊: a year's insurance, a car), both included:
   * statistics count it evenly on each of them, and everything else whole on the day it was paid.
   * Without a last day it is for every day up to today; without a first it isn't spread.
   */
  spreadFrom: dateKey.optional(),
  spreadTo: dateKey.optional(),
  /** The ledger's own ids, never published. */
  book: z.string().optional(),
  account: z.string().optional(),
  ledgerId: z.string().optional(),
  refund: z.boolean().optional(),
  reimburse: z.string().optional(),
})

/** A charge of the car: its energy in watt-hours, its cost in yuan. */
export const chargePartSchema = z.looseObject({
  ...partBase,
  type: z.enum(['AC', 'DC']).optional(),
  energyWh: z.number().nonnegative().optional(),
  cost: price.optional(),
  durationSeconds: z.number().nonnegative().optional(),
  /**
   * @deprecated Minutes, still written beside `durationSeconds` for the apps installed
   * before it; read `durationSeconds` first.
   */
  durationMin: z.number().nonnegative().optional(),
  station: z.string().optional(),
  socFrom: z.number().min(0).max(100).optional(),
  socTo: z.number().min(0).max(100).optional(),
  /** The car that charged, a device's id. */
  vehicle: id.optional(),
  /**
   * Where in the car's captured statistics it came from. A charge with one was imported, and
   * only a new import changes it: never published, and the API turns away an edit of it.
   */
  source: vehicleSourceSchema.optional(),
})

/**
 * A device, on the entry of the day it was bought: what it is and cost, and what it sold for
 * once sold. Its `id` names its picture and what the car's statistics belong to.
 */
export const devicePartSchema = z.looseObject({
  ...partBase,
  id,
  name: z.string().min(1),
  /** What kind of thing it is, like 手机 or 电脑; the use page gives each its own lane. */
  category: z.string().min(1),
  price,
  sold: z.looseObject({ on: dateKey, price }).optional(),
  /** Still owned but no longer used. */
  idle: z.boolean().optional(),
  /** A picture of it on a clear background, its key in the bucket, like `devices/<id>.webp`. */
  image: z.string().min(1).optional(),
  note: z.string().optional(),
})

/**
 * A subscription, or software bought once, on the entry of the day it started. `paidWith`,
 * the owner's name for what pays for it, is never published.
 */
export const subscriptionPartSchema = z.looseObject({
  ...partBase,
  name: z.string().min(1),
  link: z.url({ protocol: /^https?$/ }).optional(),
  price,
  currency,
  /** How often it is paid: each year, each month, or once. */
  period: z.enum(['year', 'month', 'once']),
  /**
   * When it next renews or runs out. One that renews by itself keeps the day of a renewal:
   * the next is that day on, a year or a month at a time.
   */
  renews: dateKey.optional(),
  autoRenew: z.boolean().optional(),
  paidWith: z.string().min(1).optional(),
  /** The day it stopped, once cancelled. */
  ended: dateKey.optional(),
  note: z.string().optional(),
})

/**
 * A check-in: brought over from Swarm, the venue by its name there and where in that app's
 * export it came from, so importing it again finds it rather than adding it twice; or made on
 * the phone from a stay of its footprints, the venue its place's name. The ids are never published.
 */
export const checkinPartSchema = z.looseObject({
  ...partBase,
  venue: z.string().min(1),
  /** The venue's other name there, often the local one, as `面馆` beside `Noodle House`. */
  alias: z.string().min(1).optional(),
  source: z.discriminatedUnion('app', [
    z.looseObject({
      app: z.literal('swarm'),
      checkin: z.string().min(1),
      venue: z.string().min(1).optional(),
    }),
    z.looseObject({ app: z.literal('phone') }),
  ]),
})

/** A station a ride called at on its way, as its timetable names it. */
export const viaStationSchema = z.looseObject({
  /** Like 铜陵 or 繁昌西, as the timetable has it. */
  name: z.string().min(1),
  latitude: z.number().min(-90).max(90),
  longitude: z.number().min(-180).max(180),
})

/**
 * The ride a record was reached by from the record before it, beside its `reachedBy`: the
 * flight's, train's or line's number, who ran it, when it was scheduled to leave and arrive,
 * each with its offset, the distance ridden, and the stations it called at on the way. Only
 * what is known is written.
 */
export const transitPartSchema = z.looseObject({
  ...partBase,
  /** Like `MU5101`, `G7` or `2号线`. */
  number: z.string().min(1).optional(),
  /** Like 东方航空. */
  operator: z.string().min(1).optional(),
  departs: timestamp.optional(),
  arrives: timestamp.optional(),
  /** In kilometres, as the operator counts it. */
  distanceKm: z.number().nonnegative().optional(),
  /**
   * The stations it called at between where it left and where it arrived, in order, as its
   * timetable lists them: a train's line is routed through them.
   */
  via: z.array(viaStationSchema).min(1).optional(),
})

/**
 * A day that matters, on the entry of the day it started: a birthday on the day of birth, an
 * anniversary on the day the thing happened, a deadline on its own day. One with `repeat`
 * comes round each year on that day of the calendar it follows, a lunar one on the lunar day
 * the entry's day falls on; without it, the day alone.
 */
export const occasionPartSchema = z.looseObject({
  ...partBase,
  /** What the day is, like 生日 or 提车. */
  name: z.string().min(1),
  /** Comes round each year; left out, it is the one day. */
  repeat: z.literal('year').optional(),
  /** The calendar a repeat follows; Gregorian when left out. */
  calendar: z.enum(['gregorian', 'lunar']).optional(),
  /** How the years since are said: 26 岁, 1 周年, or not at all when left out. */
  count: z.enum(['age', 'years']).optional(),
  /** What the first day is called, like 提车日; the name when left out. */
  firstLabel: z.string().min(1).optional(),
  note: z.string().optional(),
})

/** The parts by plugin; one this version doesn't know is kept as it is. */
export const entryPartsSchema = z.looseObject({
  text: textPartSchema.optional(),
  media: mediaPartSchema.optional(),
  food: foodPartSchema.optional(),
  cost: costPartSchema.optional(),
  bill: billPartSchema.optional(),
  charge: chargePartSchema.optional(),
  device: devicePartSchema.optional(),
  subscription: subscriptionPartSchema.optional(),
  checkin: checkinPartSchema.optional(),
  occasion: occasionPartSchema.optional(),
  transit: transitPartSchema.optional(),
})

export const entryLinkSchema = z.looseObject({ rel: z.string().min(1), to: ulid })

export const entrySchema = z.looseObject({
  uid: ulid,
  /** When: a timestamp with its offset, or just the day. */
  at: occurredAt,
  /** When something that lasted ended: a charge, a stay. */
  end: timestamp.optional(),
  point: entryPointSchema.optional(),
  /** The named place it was at. */
  place: id.optional(),
  parts: entryPartsSchema.default({}),
  links: z.array(entryLinkSchema).optional(),
  visibility: audienceSchema.optional(),
  /** Where it sits among its day's entries when their times don't say, lower first. */
  order: count.optional(),
  /**
   * Written into a plan, not lived: it shows only in the trip whose span holds it, never as
   * somewhere been, until it is made a real record or deleted.
   */
  planned: z.literal(true).optional(),
  /** A planned one settled by its owner: planning by AI leaves it as it is. */
  locked: z.literal(true).optional(),
  /** How it is reached from the place before it, as its owner says: driving unless it says. */
  reachedBy: way.optional(),
  published: z.looseObject({ at: timestamp }).optional(),
  createdAt: timestamp,
  updatedAt: timestamp,
})

export type Entry = z.output<typeof entrySchema>
export type EntryInput = z.input<typeof entrySchema>
export type EntryParts = Entry['parts']
export type EntryPoint = z.output<typeof entryPointSchema>

/** How a trip's route is worked out between its places: legs not driven, and back the same way. */
const routeHintsSchema = z.looseObject({
  straightLegs: z
    .array(z.looseObject({ from: id, to: id, by: z.enum(['ferry', 'plane', 'train']) }))
    .default([]),
  sameWayBack: z.array(z.looseObject({ from: id, to: id })).default([]),
})

export const collectionSchema = z
  .looseObject({
    uid: ulid,
    /** The name in its address, `2026-yunnan`: a trip's old id. */
    slug: id.optional(),
    kind: z.literal('trip'),
    title: z.string().min(1),
    span: z.looseObject({ start: occurredAt, end: occurredAt }),
    /**
     * The check-ins it runs between, leaving and coming back, either or both: that end of the
     * span is its time, and follows it when it changes. Gone from an end set by hand.
     */
    bounds: z.looseObject({ from: ulid.optional(), to: ulid.optional() }).optional(),
    /** Entries outside the span that belong to it, and inside it that don't. */
    include: z.array(ulid).default([]),
    exclude: z.array(ulid).default([]),
    /** Photos for its cover, best first. */
    covers: z.array(z.looseObject({ entry: ulid, media: ulid })).default([]),
    visibility: audienceSchema.optional(),
    route: routeHintsSchema.optional(),
    /** A trip not yet taken, set and cleared by hand, never by its dates. */
    planned: z.literal(true).optional(),
    /** A track from apps/web/src/data/music.ts. */
    music: id.optional(),
    note: z.string().optional(),
    createdAt: timestamp,
    updatedAt: timestamp,
  })
  .refine(
    (collection) => collection.span.start.slice(0, 10) <= collection.span.end.slice(0, 10),
    'The collection ends before it starts.',
  )

export type Collection = z.output<typeof collectionSchema>
export type CollectionInput = z.input<typeof collectionSchema>

/** A day of footprints, on the phone alone: `[t (ms), lng, lat, accuracy, speed?]` samples. */
export const trackSchema = z.looseObject({
  day: dateKey,
  segments: z.array(
    z.looseObject({
      mode: z.enum(['walk', 'ride', 'drive', 'train', 'flight']).optional(),
      samples: z.array(z.array(z.number()).min(4).max(5)),
    }),
  ),
})

export type Track = z.output<typeof trackSchema>

// Plugins: the data half (its part, its version, its default audience, its public fields and
// whether it keeps to the phone) shared by the site, the API and the app; each client has its
// own UI for the parts it knows, and keeps the rest as they came.

export type PluginDefault = 'inherit' | Audience

export interface Plugin {
  id: string
  version: number
  /** `inherit` follows the entry. */
  defaultVisibility: PluginDefault
  /** The only fields a public part keeps, besides `v`; all of them when left out. */
  publicFields?: readonly string[]
  /** A private part of it stays on the phone rather than going to the API, and a public one goes by its public fields alone. */
  staysOnDevice?: boolean
}

export function definePlugin(plugin: Plugin) {
  return plugin
}

export const plugins = {
  text: definePlugin({
    id: 'text',
    version: 1,
    defaultVisibility: 'inherit',
  }),
  media: definePlugin({
    id: 'media',
    version: 1,
    defaultVisibility: 'inherit',
  }),
  food: definePlugin({
    id: 'food',
    version: 1,
    defaultVisibility: 'inherit',
  }),
  cost: definePlugin({
    id: 'cost',
    version: 1,
    defaultVisibility: 'inherit',
  }),
  bill: definePlugin({
    id: 'bill',
    version: 1,
    defaultVisibility: 'private',
    publicFields: [
      'kind',
      'amount',
      'currency',
      'category',
      'note',
      'refunded',
      'spreadFrom',
      'spreadTo',
    ],
    staysOnDevice: true,
  }),
  charge: definePlugin({
    id: 'charge',
    version: 1,
    defaultVisibility: 'inherit',
    publicFields: ['type', 'energyWh', 'cost', 'durationSeconds', 'durationMin'],
  }),
  device: definePlugin({
    id: 'device',
    version: 1,
    defaultVisibility: 'inherit',
  }),
  subscription: definePlugin({
    id: 'subscription',
    version: 1,
    defaultVisibility: 'inherit',
    publicFields: [
      'name',
      'link',
      'price',
      'currency',
      'period',
      'renews',
      'autoRenew',
      'ended',
      'note',
    ],
  }),
  checkin: definePlugin({
    id: 'checkin',
    version: 1,
    defaultVisibility: 'inherit',
    publicFields: ['venue', 'alias'],
  }),
  occasion: definePlugin({
    id: 'occasion',
    version: 1,
    defaultVisibility: 'inherit',
  }),
  transit: definePlugin({
    id: 'transit',
    version: 1,
    defaultVisibility: 'inherit',
  }),
} satisfies Record<string, Plugin>

export type PluginId = keyof typeof plugins

// Modules: what a client lets the owner turn on or off as one, in 记录项 on the phone.
// Each owns the plugins whose parts are its and, past the entries, the tables it keeps (the
// car's statistics). Words and photos are every entry's and no
// module's. Off, a module's pages, rows and background work are put away and its records
// kept, so the data is the same either way; a part of a module the client doesn't know
// travels through like any other.

export interface Module {
  id: string
  /** The plugins whose parts are its. */
  plugins: readonly PluginId[]
  /** What of the data past the entries is its, by table. */
  tables: readonly TableName[]
}

export const modules = [
  { id: 'footprints', plugins: [], tables: [] },
  { id: 'steps', plugins: [], tables: [] },
  { id: 'ledger', plugins: ['bill'], tables: [] },
  { id: 'things', plugins: ['device', 'subscription'], tables: [] },
  {
    id: 'car',
    plugins: ['charge'],
    tables: ['vehicle_months', 'vehicle_assisted', 'vehicle_captures'],
  },
  { id: 'food', plugins: ['food'], tables: [] },
  { id: 'cost', plugins: ['cost'], tables: [] },
  { id: 'checkin', plugins: ['checkin'], tables: [] },
  { id: 'occasions', plugins: ['occasion'], tables: [] },
  { id: 'transit', plugins: ['transit'], tables: [] },
] as const satisfies readonly Module[]

export type ModuleId = (typeof modules)[number]['id']

/** The module a plugin belongs to; none for what every entry may hold, or a plugin unknown here. */
export function getPluginModule(pluginId: string): ModuleId | undefined {
  return modules.find((module) => (module.plugins as readonly string[]).includes(pluginId))?.id
}

function getPlugin(id: string): Plugin | undefined {
  return (plugins as Record<string, Plugin>)[id]
}

// Who sees what. An entry is public unless it says it is private. A part of a public entry
// takes its own say, else what holds it, else its plugin's default, which is private for a
// bill and the entry's own for the rest; a private entry keeps every part private.

/** An entry's audience: its own, else public. */
export function getEntryAudience(entry: Pick<Entry, 'visibility'>): Audience {
  return entry.visibility ?? 'public'
}

/**
 * A part's audience: its own, else its container's (a bill's book, on the phone), else its
 * plugin's default, following the entry for `inherit` and an unknown plugin.
 */
export function getPartAudience(
  entry: Pick<Entry, 'visibility'>,
  pluginId: string,
  part: { visibility?: Audience } | undefined,
  container?: Audience,
): Audience {
  if (getEntryAudience(entry) === 'private') {
    return 'private'
  }

  const fallback = getPlugin(pluginId)?.defaultVisibility ?? 'inherit'

  return part?.visibility ?? container ?? (fallback === 'inherit' ? 'public' : fallback)
}

/** A part down to its plugin's public fields, besides `v` and its own say; whole when the plugin names none. */
function pickPublicFields(pluginId: string, part: Record<string, unknown>) {
  const fields = getPlugin(pluginId)?.publicFields

  return fields
    ? Object.fromEntries(
        Object.entries(part).filter(
          ([key]) => key === 'v' || key === 'visibility' || fields.includes(key),
        ),
      )
    : part
}

/**
 * What of an entry the public sees: private parts gone and public ones down to their public
 * fields; undefined when the entry is private, or every part it had is.
 */
export function getPublicEntry<T extends Entry>(entry: T): T | undefined {
  if (getEntryAudience(entry) === 'private') {
    return undefined
  }

  const parts: Record<string, unknown> = {}
  let had = 0

  for (const [pluginId, part] of Object.entries(entry.parts)) {
    if (part === undefined) {
      continue
    }

    had += 1

    if (getPartAudience(entry, pluginId, part as { visibility?: Audience }) !== 'public') {
      continue
    }

    parts[pluginId] = pickPublicFields(pluginId, part as Record<string, unknown>)
  }

  if (had > 0 && Object.keys(parts).length === 0) {
    return undefined
  }

  return { ...entry, parts }
}

/**
 * What of an entry leaves the phone: of a plugin that stays on it, a private part is taken out
 * and a public one goes by its public fields alone, so nothing of the phone's own (a bill's
 * account or book) reaches the API even when sent; every other part goes as it is.
 */
export function getUploadEntry<T extends Entry>(
  entry: T,
  containers: Record<string, Audience> = {},
): T {
  const parts: Record<string, unknown> = {}

  for (const [pluginId, part] of Object.entries(entry.parts)) {
    if (part === undefined) {
      continue
    }

    if (!getPlugin(pluginId)?.staysOnDevice) {
      parts[pluginId] = part
      continue
    }

    const audience = getPartAudience(
      entry,
      pluginId,
      part as { visibility?: Audience },
      containers[pluginId],
    )

    if (audience === 'public') {
      parts[pluginId] = pickPublicFields(pluginId, part as Record<string, unknown>)
    }
  }

  return { ...entry, parts: parts as T['parts'] }
}

/** An entry with nothing but its moment and point: a place passed, a stop confirmed. */
export function isMarkEntry(entry: Pick<Entry, 'parts'>) {
  return Object.values(entry.parts).every((part) => part === undefined)
}

/**
 * Whether an entry is a check-in the public sees: its place is somewhere a trip passed, a stop
 * of its route like a mark, where a private one stays off it.
 */
export function isPublicCheckin(entry: Pick<Entry, 'parts' | 'visibility'>) {
  return (
    entry.parts.checkin !== undefined &&
    getPartAudience(entry, 'checkin', entry.parts.checkin as { visibility?: Audience }) === 'public'
  )
}

/** Whether an entry was written into a plan rather than lived. */
export function isPlannedEntry(entry: Pick<Entry, 'planned'>) {
  return entry.planned === true
}

/** Whether a collection holds an entry: in its span, or included, and not excluded. */
export function isInCollection(collection: Collection, entry: Pick<Entry, 'uid' | 'at'>) {
  if (collection.exclude.includes(entry.uid)) {
    return false
  }

  if (collection.include.includes(entry.uid)) {
    return true
  }

  return isWithin(entry.at, collection.span.start, collection.span.end)
}

/** Whether a moment falls in a span whose ends are timestamps or whole days. */
export function isWithin(at: string, start: string, end: string) {
  const day = at.slice(0, 10)

  if (start.length === 10 || at.length === 10) {
    if (day < start.slice(0, 10)) return false
  } else if (Date.parse(at) < Date.parse(start)) {
    return false
  }

  if (end.length === 10 || at.length === 10) {
    return day <= end.slice(0, 10)
  }

  return Date.parse(at) <= Date.parse(end)
}

// From the first shape and back. A Moment is an entry of words, photos and a meal; a trip a
// collection, its old id kept as the slug and its waypoints marks of their own. Both ways
// are exact, so `data/` can move over and back again without losing a field. The `topic` an
// older app still sends is dropped either way.

const MOMENT_KEYS = new Set([
  'uid',
  'occurredAt',
  'places',
  'text',
  'hidden',
  'topic',
  'media',
  'food',
  'cost',
  'trip',
  'order',
  'published',
  'createdAt',
  'updatedAt',
])

/** A Moment as an entry. A hidden one is private. */
export function momentToEntry(moment: MomentRecord): Entry {
  const rest = Object.fromEntries(Object.entries(moment).filter(([key]) => !MOMENT_KEYS.has(key)))
  const parts: Record<string, unknown> = { text: { v: 1, text: moment.text } }

  if (moment.media.length > 0) {
    parts.media = { v: 1, items: moment.media }
  }

  // A meal is a cost of the kind food; any other cost is the Moment's own.
  if (moment.food) {
    const { dishes, bill, ...food } = moment.food
    parts.cost = {
      v: 1,
      ...food,
      kind: 'food',
      items: dishes,
      ...(bill
        ? Object.fromEntries(Object.entries(bill).filter(([, value]) => value !== undefined))
        : {}),
    }
  } else if (moment.cost) {
    parts.cost = { v: 1, ...moment.cost }
  }

  return {
    ...rest,
    uid: moment.uid,
    at: moment.occurredAt,
    ...(moment.places[0] ? { place: moment.places[0] } : {}),
    parts: parts as EntryParts,
    ...(moment.hidden ? { visibility: 'private' as const } : {}),
    ...(moment.order ? { order: moment.order } : {}),
    ...(moment.published ? { published: moment.published } : {}),
    createdAt: moment.createdAt,
    updatedAt: moment.updatedAt,
  }
}

const ENTRY_KEYS = new Set([
  'uid',
  'at',
  'end',
  'point',
  'place',
  'parts',
  'links',
  'visibility',
  'topic',
  'order',
  'published',
  'createdAt',
  'updatedAt',
])

/**
 * An entry as a Moment, for what still reads the first shape: its words, photos, and a meal or a cost;
 * other parts, and those private by their own say, are left out. Hidden when private by its own say.
 */
export function entryToMoment(entry: Entry, trip?: string): MomentRecord {
  const rest = Object.fromEntries(Object.entries(entry).filter(([key]) => !ENTRY_KEYS.has(key)))
  // A part made private by its own say isn't the first shape's to show. A meal kept the old
  // way is read as the cost it now is.
  const media = entry.parts.media?.visibility === 'private' ? undefined : entry.parts.media
  const part = entry.parts.cost ?? (entry.parts.food && foodToCost(entry.parts.food))
  const shown = part?.visibility === 'private' ? undefined : part
  const { v: _v, visibility: _visibility, kind, ...cost } = shown ?? ({} as CostPart)
  const { items, amount, people, currency: costCurrency, ...meal } = cost

  return {
    ...rest,
    uid: entry.uid,
    occurredAt: entry.at,
    ...(entry.end ? { end: entry.end } : {}),
    places: entry.place ? [entry.place] : [],
    text: entry.parts.text?.text ?? '',
    hidden: entry.visibility === 'private',
    media: (media?.items ?? []).map(({ point: _point, ...item }) => item) as MomentRecord['media'],
    // In the first shape a meal is its `food`, what it cost its bill; any other cost is `cost`.
    ...(shown && kind === 'food'
      ? {
          food: {
            ...meal,
            dishes: items ?? [],
            ...(amount === undefined
              ? {}
              : {
                  bill: {
                    amount,
                    ...(people ? { people } : {}),
                    ...(costCurrency ? { currency: costCurrency } : {}),
                  },
                }),
          } as MomentRecord['food'],
        }
      : {}),
    ...(shown && kind !== 'food'
      ? { cost: { ...cost, ...(kind ? { kind } : {}) } as MomentRecord['cost'] }
      : {}),
    ...(trip ? { trip } : {}),
    ...(entry.order ? { order: entry.order } : {}),
    ...(entry.published ? { published: entry.published } : {}),
    createdAt: entry.createdAt,
    updatedAt: entry.updatedAt,
  }
}

/** Whether an entry is a Moment in the first shape: it has words. */
export function isMomentEntry(entry: Pick<Entry, 'parts'>) {
  return entry.parts.text !== undefined
}

const TRIP_KEYS = new Set([
  'id',
  'title',
  'start',
  'end',
  'music',
  'note',
  'waypoints',
  'straightLegs',
  'sameWayBack',
  'covers',
  'startAt',
  'endAt',
  'createdAt',
  'updatedAt',
])

/**
 * A trip as a collection, with its waypoints as marks: a waypoint that followed the one before
 * takes that one's day alone. `moments` are those naming it, or naming another trip in its span.
 */
export function tripToCollection(
  trip: TripRecord,
  moments: readonly Pick<MomentRecord, 'uid' | 'occurredAt' | 'trip'>[] = [],
): { collection: Collection; marks: Entry[] } {
  const rest = Object.fromEntries(Object.entries(trip).filter(([key]) => !TRIP_KEYS.has(key)))
  const uid = getStableUlid(trip.createdAt, `trip:${trip.id}`)
  const inSpan = (at: string) => isWithin(at, trip.startAt ?? trip.start, trip.endAt ?? trip.end)
  let previous: string | undefined
  const marks = trip.waypoints.map((waypoint, index): Entry => {
    const at = waypoint.at ?? previous!.slice(0, 10)
    previous = waypoint.at ?? previous

    return {
      uid: getStableUlid(waypoint.at ?? trip.createdAt, `waypoint:${trip.id}:${index}`),
      at,
      place: waypoint.place,
      parts: {},
      ...(waypoint.by ? { reachedBy: waypoint.by } : {}),
      order: index + 1,
      // A trip was public as soon as it was written, its waypoints with it.
      published: { at: trip.updatedAt },
      createdAt: trip.createdAt,
      updatedAt: trip.updatedAt,
    }
  })

  return {
    collection: {
      ...rest,
      uid,
      slug: trip.id,
      kind: 'trip',
      title: trip.title,
      span: { start: trip.startAt ?? trip.start, end: trip.endAt ?? trip.end },
      include: moments
        .filter((moment) => moment.trip === trip.id && !inSpan(moment.occurredAt))
        .map((moment) => moment.uid),
      exclude: moments
        .filter((moment) => moment.trip && moment.trip !== trip.id && inSpan(moment.occurredAt))
        .map((moment) => moment.uid),
      covers: trip.covers.map((cover) => ({ entry: cover.moment, media: cover.media })),
      ...(trip.straightLegs.length > 0 || trip.sameWayBack.length > 0
        ? { route: { straightLegs: trip.straightLegs, sameWayBack: trip.sameWayBack } }
        : {}),
      ...(trip.music ? { music: trip.music } : {}),
      ...(trip.note === undefined ? {} : { note: trip.note }),
      createdAt: trip.createdAt,
      updatedAt: trip.updatedAt,
    },
    marks,
  }
}

const COLLECTION_KEYS = new Set([
  'uid',
  'slug',
  'kind',
  'title',
  'span',
  'bounds',
  'include',
  'exclude',
  'covers',
  'visibility',
  'route',
  'music',
  'note',
  'createdAt',
  'updatedAt',
])

/**
 * A collection as a trip, for what still reads the first shape: its marks with a place, in its
 * span, become the waypoints, one on the day of the waypoint before it following that one.
 */
export function collectionToTrip(collection: Collection, entries: readonly Entry[]): TripRecord {
  const rest = Object.fromEntries(
    Object.entries(collection).filter(([key]) => !COLLECTION_KEYS.has(key)),
  )
  const inside = (entry: Entry) => entry.place !== undefined && isInCollection(collection, entry)
  const marks = entries
    .filter((entry) => isMarkEntry(entry) && inside(entry))
    .toSorted((a, b) => (a.order ?? 0) - (b.order ?? 0) || compareAt(a.at, b.at))
  // Its public check-ins pass where they were too, each among the marks by its time: a mark
  // with a day alone is at the time of the one before it.
  const checkins = entries
    .filter((entry) => isPublicCheckin(entry) && !isMomentEntry(entry) && inside(entry))
    .toSorted((a, b) => compareTimes(a.at, b.at))
  const stops: Entry[] = []
  let reached: string | undefined
  for (const mark of marks) {
    const at =
      mark.at.length === 10 && reached !== undefined && reached.slice(0, 10) === mark.at
        ? reached
        : mark.at
    while (checkins.length > 0 && compareTimes(checkins[0]!.at, at) < 0) {
      stops.push(checkins.shift()!)
    }
    stops.push(mark)
    reached = at
  }
  stops.push(...checkins)
  let previous: string | undefined
  // Each says how it was reached, over the trip's own notes for its leg.
  const waypoints = stops.map((mark) => {
    const follows =
      mark.at.length === 10 && previous !== undefined && previous.slice(0, 10) === mark.at
    previous = follows ? previous : mark.at

    const ride = getRideTimes(mark)

    return {
      ...(follows ? {} : { at: mark.at }),
      place: mark.place!,
      ...(mark.reachedBy ? { by: mark.reachedBy } : {}),
      ...(ride ? { ride } : {}),
    }
  })

  return {
    ...rest,
    id: collection.slug ?? collection.uid.toLowerCase(),
    title: collection.title,
    start: collection.span.start.slice(0, 10),
    end: collection.span.end.slice(0, 10),
    ...(collection.span.start.length > 10 ? { startAt: collection.span.start } : {}),
    ...(collection.span.end.length > 10 ? { endAt: collection.span.end } : {}),
    ...(collection.music ? { music: collection.music } : {}),
    ...(collection.note === undefined ? {} : { note: collection.note }),
    waypoints,
    straightLegs: collection.route?.straightLegs ?? [],
    sameWayBack: collection.route?.sameWayBack ?? [],
    covers: collection.covers.map((cover) => ({ moment: cover.entry, media: cover.media })),
    createdAt: collection.createdAt,
    updatedAt: collection.updatedAt,
  }
}

/**
 * When the ride that reached [entry] left and arrived, as its public `transit` part says, and
 * where it called on the way: what was recorded between the two times was on board, and a
 * train's line runs through those stations. Undefined when it says neither.
 */
export function getRideTimes(entry: Entry) {
  const transit = getPublicEntry(entry)?.parts.transit
  const via = transit?.via?.map(({ name, latitude, longitude }) => ({ name, latitude, longitude }))

  return transit?.departs || via
    ? {
        ...(transit?.departs ? { departs: transit.departs } : {}),
        ...(transit?.arrives && transit.departs ? { arrives: transit.arrives } : {}),
        ...(via ? { via } : {}),
      }
    : undefined
}

function compareAt(a: string, b: string) {
  return a < b ? -1 : a > b ? 1 : 0
}

/** Orders days and times: a day before any time on it, times by the moment they name. */
function compareTimes(a: string, b: string) {
  const days = compareAt(a.slice(0, 10), b.slice(0, 10))

  if (days !== 0 || a.length <= 10 || b.length <= 10) {
    return days || a.length - b.length
  }

  return Date.parse(a) - Date.parse(b)
}

const CROCKFORD = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'

/**
 * A ULID that is the same each time for the same time and seed, so a migration run twice
 * names things the same: the time's milliseconds, then 80 bits of the seed's FNV-1a hashes.
 */
export function getStableUlid(time: string, seed: string) {
  let milliseconds = Date.parse(time.length === 10 ? `${time}T00:00:00Z` : time)
  let head = ''

  for (let index = 0; index < 10; index += 1) {
    head = CROCKFORD[milliseconds % 32]! + head
    milliseconds = Math.floor(milliseconds / 32)
  }

  let tail = ''

  for (let round = 0; tail.length < 16; round += 1) {
    let hash = 0x811c9dc5

    for (const character of `${round}:${seed}`) {
      hash ^= character.codePointAt(0)!
      hash = Math.imul(hash, 0x01000193) >>> 0
    }

    for (let index = 0; index < 6 && tail.length < 16; index += 1) {
      tail += CROCKFORD[hash & 31]
      hash >>>= 5
    }
  }

  return head + tail
}

// Where each lives under `data/`: an entry by its month like a Moment, a collection by its
// slug (or uid).

/** An entry's file under `data/`, like `entries/2026/10/01K7….json`. */
export function getEntryFile(entry: Pick<Entry, 'at' | 'uid'>) {
  return `entries/${entry.at.slice(0, 4)}/${entry.at.slice(5, 7)}/${entry.uid}.json`
}

/** A collection's file under `data/`, like `collections/2026-yunnan.json`. */
export function getCollectionFile(collection: Pick<Collection, 'slug' | 'uid'>) {
  return `collections/${getCollectionKey(collection)}.json`
}

/** What a collection is known by in addresses and the database: its slug, else its uid in lowercase. */
export function getCollectionKey(collection: Pick<Collection, 'slug' | 'uid'>) {
  return collection.slug ?? collection.uid.toLowerCase()
}

/** Whether an entry is a charge imported from the car's statistics, which only an import changes. */
export function isImportedCharge(entry: Pick<Entry, 'parts'>) {
  return entry.parts.charge?.source !== undefined
}

// What a record's schema can't see on its own: the ids that name devices across entries, and
// the fields no plugin knows, which a loose schema keeps rather than turns away.

export interface EntryIssue {
  uid: string
  message: string
}

/**
 * Where entries disagree about devices: an id given to more than one device, or a charge
 * naming a car that no device is. Only `uids`, when given, are reported on.
 */
export function getDeviceIssues(entries: readonly Entry[], uids?: ReadonlySet<string>) {
  const issues: EntryIssue[] = []
  const owners = new Map<string, string[]>()

  for (const entry of entries) {
    const device = entry.parts.device

    if (device) {
      owners.set(device.id, [...(owners.get(device.id) ?? []), entry.uid])
    }
  }

  for (const entry of entries) {
    if (uids && !uids.has(entry.uid)) {
      continue
    }

    const device = entry.parts.device
    const others = device ? owners.get(device.id)!.filter((uid) => uid !== entry.uid) : []

    if (device && others.length > 0) {
      issues.push({
        uid: entry.uid,
        message: `The device id ${device.id} is also ${others.join(', ')}'s.`,
      })
    }

    const vehicle = entry.parts.charge?.vehicle

    if (vehicle && !owners.has(vehicle)) {
      issues.push({ uid: entry.uid, message: `The charge names ${vehicle}, which no device is.` })
    }
  }

  return issues
}

const knownFields = (schema: { shape: Record<string, unknown> }) =>
  new Set(Object.keys(schema.shape))
const ENTRY_FIELDS = knownFields(entrySchema)
const PART_FIELDS: Record<string, Set<string>> = Object.fromEntries(
  Object.entries(entryPartsSchema.shape).map(([pluginId, schema]) => [
    pluginId,
    knownFields(schema.unwrap()),
  ]),
)

/**
 * The fields of an entry, and of the parts of the plugins this version knows, that the spec
 * doesn't name: likely a typo, or a field of a newer version. Parts of plugins it doesn't know
 * aren't looked into.
 */
export function getUnknownFields(entry: Record<string, unknown>) {
  const unknown = Object.keys(entry).filter((key) => !ENTRY_FIELDS.has(key))
  const parts = (entry.parts ?? {}) as Record<string, Record<string, unknown> | undefined>

  for (const [pluginId, part] of Object.entries(parts)) {
    const fields = PART_FIELDS[pluginId]

    if (fields && part) {
      unknown.push(
        ...Object.keys(part)
          .filter((key) => !fields.has(key))
          .map((key) => `parts.${pluginId}.${key}`),
      )
    }
  }

  return unknown
}
