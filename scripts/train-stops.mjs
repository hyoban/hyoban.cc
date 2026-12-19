import { readFile, writeFile } from 'node:fs/promises'
import { join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

import { listJsonFiles } from '../apps/web/src/data/store.ts'

// vp run data:stops [--all] [<number>...]
//
// Fills in the stations each train ride called at on the way (its `transit` part's `via`),
// from 12306's timetable: the rides reached by train with a number and both times, none
// with stations yet unless --all, or only the numbers given. 12306 keeps no past
// timetables, so a ride is matched to the train's timetable of the coming days: where it
// leaves at the ride's departure and arrives at its arrival to the minute, else, as times
// shift, where it calls at the station the ride left from and then the one it reached, by
// name; anything else is left as it is and said. Each station is the place of that name in
// data/places.json, else OpenStreetMap's station of that name by Photon.
// Run `vp run data:export` first; then push the files it names with `vp run data:push`.

const root = fileURLToPath(new URL('../', import.meta.url))
const dataRoot = join(root, 'data')
const argv = process.argv.slice(2)
const all = argv.includes('--all')
const numbers = new Set(argv.filter((argument) => !argument.startsWith('--')))
const USER_AGENT = 'Mozilla/5.0 (train stops)'
const places = JSON.parse(await readFile(join(dataRoot, 'places.json'), 'utf8'))

const files = listJsonFiles('entries', dataRoot).map((file) => join(dataRoot, file))
const rides = []
// What happened at a place, in order: where a ride left from is the last before it left.
const placed = []

for (const file of files) {
  const entry = JSON.parse(await readFile(file, 'utf8'))
  const transit = entry.parts?.transit

  if (entry.place && !entry.planned && entry.at.length > 10) {
    placed.push(entry)
  }

  if (
    entry.reachedBy === 'train' &&
    !entry.planned &&
    transit?.number &&
    transit.departs &&
    transit.arrives &&
    (all || !transit.via) &&
    (numbers.size === 0 || numbers.has(transit.number))
  ) {
    rides.push({ file, entry, transit })
  }
}

rides.sort((first, second) => first.entry.at.localeCompare(second.entry.at))
placed.sort((first, second) => Date.parse(first.at) - Date.parse(second.at))

const timetables = new Map()
const stations = new Map()
const changed = []

for (const { file, entry, transit } of rides) {
  const label = `${entry.at.slice(0, 10)} ${transit.number} → ${places[entry.place]?.name ?? entry.place}`
  const stops = await timetableOf(transit.number)

  if (!stops) {
    console.log(`${label}: 12306 has no timetable for it in the coming days`)
    continue
  }

  const timed = findCalls(
    stops,
    (stop) => stop.departs === clock(transit.departs),
    (stop) => stop.arrives === clock(transit.arrives),
  )
  const left = placed.findLast((record) => Date.parse(record.at) <= Date.parse(transit.departs))
  const [from, to] = [stationName(left?.place), stationName(entry.place)]
  const named =
    timed ??
    (from && to
      ? findCalls(
          stops,
          (stop) => stop.name === from,
          (stop) => stop.name === to,
        )
      : undefined)

  if (!named) {
    console.log(
      `${label}: today's timetable has neither its times ${clock(transit.departs)}–${clock(transit.arrives)} nor ${from ?? '?'} then ${to ?? '?'}`,
    )
    continue
  }

  const [leaves, arrives] = named

  const between = stops.slice(leaves + 1, arrives)
  const via = []

  for (const stop of between) {
    const point = await stationOf(stop.name)

    if (!point) {
      break
    }

    via.push({ name: stop.name, ...point })
  }

  if (via.length < between.length) {
    console.log(`${label}: no place found for ${between[via.length].name}站`)
    continue
  }

  const route = [stops[leaves].name, ...between.map((stop) => stop.name), stops[arrives].name]

  if (JSON.stringify(transit.via ?? []) === JSON.stringify(via)) {
    console.log(`${label}: already ${route.join(' → ')}`)
    continue
  }

  const parts = { ...entry.parts, transit: { ...transit } }

  if (via.length > 0) {
    parts.transit.via = via
  } else {
    delete parts.transit.via
  }

  await writeFile(file, `${JSON.stringify({ ...entry, parts }, null, 2)}\n`)
  changed.push(relative(root, file))
  console.log(
    `${label}: ${route.join(' → ')}${timed ? '' : ` (by its stations; now ${stops[leaves].departs}–${stops[arrives].arrives})`}`,
  )
}

console.log(`\nUpdated ${changed.length} of ${rides.length} ride(s).`)

if (changed.length > 0) {
  console.log(`Push them with:\nvp run data:push ${changed.join(' ')}`)
}

/** Where in [stops] the ride left and arrived: the first that [leaves], then the first after it that [arrives]. */
function findCalls(stops, leaves, arrives) {
  const from = stops.findIndex(leaves)
  const to = stops.findIndex((stop, index) => index > from && arrives(stop))

  return from >= 0 && to >= 0 ? [from, to] : undefined
}

/** A place's station as 12306 names it, without 站: its own station's name, else its name. */
function stationName(id) {
  const place = places[id]
  const name = place?.station?.name ?? (place?.kind === 'station' ? place.name : undefined)

  return name?.replace(/站$/, '')
}

/** A record's time of day, `HH:mm`, as the timetable writes it. */
function clock(stamp) {
  return stamp.slice(11, 16)
}

/**
 * A train's stops in order, each with its name and its times of arriving and leaving: its
 * timetable on the first of the coming days it runs, or undefined when none.
 */
async function timetableOf(number) {
  if (timetables.has(number)) {
    return timetables.get(number)
  }

  let stops

  for (let days = 1; days <= 7 && !stops; days += 1) {
    const date = new Date(Date.now() + days * 86_400_000).toISOString().slice(0, 10)
    const search = await getJson(
      `https://search.12306.cn/search/v1/train/search?keyword=${encodeURIComponent(number)}&date=${date.replaceAll('-', '')}`,
    )
    const train = search?.data?.find((found) => found.station_train_code === number)

    if (!train) {
      continue
    }

    const info = await getJson(
      `https://kyfw.12306.cn/otn/queryTrainInfo/query?leftTicketDTO.train_no=${train.train_no}&leftTicketDTO.train_date=${date}&rand_code=`,
    )
    const listed = info?.data?.data

    if (listed?.length) {
      stops = listed.map((stop) => ({
        name: stop.station_name.trim(),
        arrives: stop.arrive_time,
        departs: stop.start_time,
      }))
    }
  }

  timetables.set(number, stops)
  return stops
}

/**
 * Where the station named [name] (as 12306 names it, without 站) is: the place of that name
 * in data/places.json, its own station's point if it has one, else OpenStreetMap's station of
 * that name, as Photon finds it.
 */
async function stationOf(name) {
  if (stations.has(name)) {
    return stations.get(name)
  }

  const known = Object.values(places).find(
    (place) => place.name === `${name}站` || place.station?.name === `${name}站`,
  )
  const own = known && (known.station?.name === `${name}站` ? known.station : known)
  let point = own && { latitude: own.latitude, longitude: own.longitude }

  if (!point) {
    const url = `https://photon.komoot.io/api/?q=${encodeURIComponent(`${name}站`)}&osm_tag=railway:station&limit=10`
    // Once more after a pause, as Photon turns some away when asked often.
    const found = (await getJson(url)) ?? (await getJson(url, 5000))

    if (!found) {
      return undefined
    }

    const station = found?.features?.find(
      (feature) =>
        feature.properties.countrycode === 'CN' &&
        [name, `${name}站`].includes(feature.properties.name),
    )

    if (station) {
      const [longitude, latitude] = station.geometry.coordinates
      point = { latitude: round(latitude), longitude: round(longitude) }
    }
  }

  stations.set(name, point)
  return point
}

function round(degrees) {
  return Number(degrees.toFixed(6))
}

/** A JSON answer, or undefined; a second or [pause] apart, as public services ask. */
async function getJson(url, pause = 1000) {
  await new Promise((resolve) => setTimeout(resolve, pause))

  try {
    const response = await fetch(url, { headers: { 'User-Agent': USER_AGENT } })
    return response.ok ? await response.json() : undefined
  } catch {
    return undefined
  }
}
