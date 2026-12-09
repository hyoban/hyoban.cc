import { mkdir, writeFile } from 'node:fs/promises'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

// The metro networks a ride's leg is drawn along, from OpenStreetMap's route relations
// (© OpenStreetMap contributors, ODbL): for each line one running, its track joined into one
// line and its stations placed on it. The API and the Android app both read the file and
// find a ride's way along it the same way (`@hyoban/trip-map`'s `routeMetro`, `MetroLines.kt`).
// A city not listed here keeps its metro legs straight. Run it again when a line opens.

const root = fileURLToPath(new URL('../', import.meta.url))
const output = join(root, 'apps/api/src/metro/metro-lines.json')
/** The networks taken, each by the `network` its route relations carry. */
const NETWORKS = [{ city: '苏州', network: '苏州轨道交通' }]
/** Public Overpass instances, asked in turn: each is often busy. */
const OVERPASS = [
  'https://overpass-api.de/api/interpreter',
  'https://maps.mail.ru/osm/tools/overpass/api/interpreter',
  'https://overpass.private.coffee/api/interpreter',
]
/** About 3 m: a track's curves stay round. */
const TOLERANCE = 0.00003

async function ask(query) {
  let last

  for (const url of OVERPASS) {
    try {
      const response = await fetch(url, {
        body: new URLSearchParams({ data: query }),
        headers: { 'User-Agent': 'generate-metro-lines' },
        method: 'POST',
      })

      if (response.ok) {
        return await response.json()
      }

      last = new Error(`${url}: ${response.status} ${response.statusText}`)
    } catch (caught) {
      last = caught
    }
  }

  throw last
}

const same = (a, b) => a[0] === b[0] && a[1] === b[1]

/** A relation's track ways joined end to end, each turned to follow the one before. */
function joinWays(relation) {
  const ways = relation.members
    .filter((member) => member.type === 'way' && member.geometry)
    .map((member) => member.geometry.map(({ lat, lon }) => [lon, lat]))

  if (ways.length === 0) {
    throw new Error(`${relation.tags.name}: no track`)
  }

  if (
    ways.length > 1 &&
    !same(ways[0].at(-1), ways[1][0]) &&
    !same(ways[0].at(-1), ways[1].at(-1))
  ) {
    ways[0].reverse()
  }

  const line = [...ways[0]]

  for (const way of ways.slice(1)) {
    if (same(way[0], line.at(-1))) {
      line.push(...way.slice(1))
    } else if (same(way.at(-1), line.at(-1))) {
      line.push(...way.toReversed().slice(1))
    } else {
      throw new Error(`${relation.tags.name}: its track has a gap`)
    }
  }

  return line
}

/** Each stop's index on the line, in the relation's order; undefined when one is off it. */
function placeStops(relation, line, names) {
  const stops = []
  let last = 0

  for (const member of relation.members) {
    if (member.type !== 'node') {
      continue
    }

    const at = line.findIndex(
      (point, index) => index >= last && same(point, [member.lon, member.lat]),
    )

    if (at < 0) {
      return undefined
    }

    last = at
    stops.push([names.get(member.ref), at])
  }

  return stops
}

/** Douglas–Peucker between two kept points, in degrees with longitudes shortened by latitude. */
function simplify(line) {
  if (line.length < 3) {
    return line
  }

  const scale = Math.cos((line[0][1] * Math.PI) / 180)
  const keep = new Set([0, line.length - 1])
  const spans = [[0, line.length - 1]]

  while (spans.length > 0) {
    const [first, last] = spans.pop()
    const [ax, ay] = [line[first][0] * scale, line[first][1]]
    const [bx, by] = [line[last][0] * scale, line[last][1]]
    const length = Math.hypot(bx - ax, by - ay)
    let far = -1
    let most = TOLERANCE

    for (let index = first + 1; index < last; index++) {
      const [x, y] = [line[index][0] * scale, line[index][1]]
      const off =
        length === 0
          ? Math.hypot(x - ax, y - ay)
          : Math.abs((bx - ax) * (ay - y) - (ax - x) * (by - ay)) / length

      if (off > most) {
        most = off
        far = index
      }
    }

    if (far >= 0) {
      keep.add(far)
      spans.push([first, far], [far, last])
    }
  }

  return line.filter((_, index) => keep.has(index))
}

/** One line as the file keeps it: simplified between its stations, which stay on it. */
function toLine(city, ref, line, stops) {
  const points = []
  const placed = []

  // The track before the first station and after the last carries no ride.
  for (const [index, [name, at]] of stops.entries()) {
    if (index === 0) {
      points.push(line[at])
    } else {
      points.push(...simplify(line.slice(stops[index - 1][1], at + 1)).slice(1))
    }

    placed.push([name, points.length - 1])
  }

  return {
    city,
    ref,
    stops: placed,
    line: points.flatMap(([longitude, latitude]) => [
      Number(longitude.toFixed(5)),
      Number(latitude.toFixed(5)),
    ]),
  }
}

const lines = []
let asOf

for (const { city, network } of NETWORKS) {
  const answer = await ask(
    `[out:json][timeout:150];relation["route"="subway"]["network"="${network}"]->.r;.r out geom;node(r.r);out tags;`,
  )
  const names = new Map(
    answer.elements
      .filter((element) => element.type === 'node' && element.tags?.name)
      .map((element) => [element.id, element.tags.name]),
  )
  const runs = answer.elements
    .filter((element) => element.type === 'relation' && element.tags.ref)
    .map((relation) => {
      const line = joinWays(relation)
      const stops = placeStops(relation, line, names) ?? placeStops(relation, line.reverse(), names)

      if (!stops || stops.length < 2 || stops.some(([name]) => !name)) {
        throw new Error(`${relation.tags.name}: its stations aren't on its track`)
      }

      return { line, ref: relation.tags.ref, stops }
    })
    // The longest running of a line first, and one order every time.
    .sort(
      (a, b) =>
        Number.parseInt(a.ref, 10) - Number.parseInt(b.ref, 10) ||
        b.stops.length - a.stops.length ||
        (a.stops[0][0] < b.stops[0][0] ? -1 : 1),
    )
  const kept = []

  // The way back, a short turn and an express call nowhere a kept running doesn't: left out.
  for (const run of runs) {
    const covered = kept.some(
      (other) =>
        other.ref === run.ref &&
        run.stops.every(([name]) => other.stops.some(([otherName]) => otherName === name)),
    )

    if (!covered) {
      kept.push(run)
    }
  }

  lines.push(...kept.map(({ line, ref, stops }) => toLine(city, ref, line, stops)))
  asOf = answer.osm3s?.timestamp_osm_base?.slice(0, 10) ?? asOf
  console.log(
    `${city}: ${kept.length} lines, ${new Set(kept.flatMap(({ stops }) => stops.map(([name]) => name))).size} stations`,
  )
}

await mkdir(dirname(output), { recursive: true })
await writeFile(
  output,
  `${JSON.stringify({ attribution: '© OpenStreetMap contributors', asOf, lines })}\n`,
)
console.log(`Wrote ${output}`)
