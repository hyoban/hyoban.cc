import { getDistanceKm } from './geo.ts'
import type { MapLocation } from './locations.ts'

// A metro ride's way along its tracks, found on a network kept as data rather than asked of
// a router: metro lines don't join each other, so a rail router can't change trains. The
// network is one running of each line with its stations placed on it
// (`scripts/generate-metro-lines.mjs` writes hyoban.cc's from OpenStreetMap). The Android app
// finds the same way from the same file (`MetroLines.kt`); change both together.

/** One running of a line: its track, and each station's place on it. */
export type MetroLine = Readonly<{
  /** Stations of one name are one station only within a city. */
  city: string
  /** The line's number; runnings sharing it are changed between freely. */
  ref: string
  /** Each station's name and the index of its point on the track, in the track's order. */
  stops: readonly (readonly [name: string, at: number])[]
  /** The track, as longitude, latitude, longitude, latitude and so on. */
  line: readonly number[]
}>

export type MetroNetwork = Readonly<{ lines: readonly MetroLine[] }>

/** How far from a station a ride's end may be, in kilometres; further, and it isn't routed. */
export const METRO_STATION_REACH_KM = 1.5

/** What changing lines costs, in kilometres of track: a longer ride is taken to change less. */
const CHANGE_KM = 4

type Stop = Readonly<{ line: number; index: number; station: string; km: number }>

/**
 * The way from the station nearest `from` to the one nearest `to`: the shortest along the
 * tracks, counting each change of line as `CHANGE_KM`. Undefined when either is further than
 * `METRO_STATION_REACH_KM` from every station, when both are at one station, or when the
 * tracks don't join them.
 */
export function routeMetro(network: MetroNetwork, from: MapLocation, to: MapLocation) {
  const pointAt = (line: MetroLine, at: number) =>
    [line.line[at * 2]!, line.line[at * 2 + 1]!] as [number, number]
  const stops: Stop[] = []

  for (const [index, line] of network.lines.entries()) {
    let km = 0
    let reached = 0

    for (const [stopIndex, [name, at]] of line.stops.entries()) {
      for (; reached < at; reached++) {
        km += getDistanceKm(pointAt(line, reached), pointAt(line, reached + 1))
      }

      stops.push({ index: stopIndex, km, line: index, station: `${line.city}/${name}` })
    }
  }

  const stationNear = (place: MapLocation) => {
    let nearest: string | undefined
    let least = METRO_STATION_REACH_KM

    for (const stop of stops) {
      const line = network.lines[stop.line]!
      const away = getDistanceKm(pointAt(line, line.stops[stop.index]![1]), [
        place.longitude,
        place.latitude,
      ])

      if (away < least) {
        least = away
        nearest = stop.station
      }
    }

    return nearest
  }
  const start = stationNear(from)
  const end = stationNear(to)

  if (start === undefined || end === undefined || start === end) {
    return undefined
  }

  const cost = stops.map((stop) => (stop.station === start ? 0 : Infinity))
  const before = stops.map(() => -1)
  const done = stops.map(() => false)
  let last = -1

  for (;;) {
    let next = -1

    for (let index = 0; index < stops.length; index++) {
      if (!done[index] && cost[index]! < Infinity && (next < 0 || cost[index]! < cost[next]!)) {
        next = index
      }
    }

    if (next < 0) {
      return undefined
    }

    if (stops[next]!.station === end) {
      last = next
      break
    }

    done[next] = true

    const stop = stops[next]!
    const reach = (other: number, km: number) => {
      if (cost[next]! + km < cost[other]!) {
        cost[other] = cost[next]! + km
        before[other] = next
      }
    }

    // Along its own line either way, then onto the station's other lines.
    for (const other of [next - 1, next + 1]) {
      if (stops[other]?.line === stop.line) {
        reach(other, Math.abs(stops[other]!.km - stop.km))
      }
    }

    for (let other = 0; other < stops.length; other++) {
      if (other !== next && stops[other]!.station === stop.station) {
        const sameRef = network.lines[stops[other]!.line]!.ref === network.lines[stop.line]!.ref

        reach(other, sameRef ? 0 : CHANGE_KM)
      }
    }
  }

  const path: number[] = []

  for (let index = last; index >= 0; index = before[index]!) {
    path.unshift(index)
  }

  const coordinates: [number, number][] = []
  let km = 0

  for (const [index, at] of path.slice(1).entries()) {
    const stop = stops[at]!
    const previous = stops[path[index]!]!

    if (previous.line !== stop.line) {
      continue
    }

    const line = network.lines[stop.line]!
    const first = line.stops[previous.index]![1]
    const end = line.stops[stop.index]![1]
    const step = end > first ? 1 : -1

    km += Math.abs(stop.km - previous.km)

    for (let point = first; point !== end + step; point += step) {
      const [longitude, latitude] = pointAt(line, point)
      const tail = coordinates.at(-1)

      if (tail?.[0] !== longitude || tail[1] !== latitude) {
        coordinates.push([longitude, latitude])
      }
    }
  }

  return { coordinates, distance: Math.round(km * 1000) }
}
