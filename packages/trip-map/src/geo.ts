// Geometry shared by the build (trip distances) and the trip player (camera and route).

/** A `[longitude, latitude]` pair, as GeoJSON and Mapbox use. */
export type Coordinates = readonly [number, number]

/** A point on the earth, as a pair or as a place with `latitude` and `longitude`. */
export type LngLatLike = Coordinates | Readonly<{ latitude: number; longitude: number }>

export const EARTH_RADIUS_KM = 6371

export function toCoordinates(point: LngLatLike): Coordinates {
  return Array.isArray(point)
    ? (point as Coordinates)
    : [(point as { longitude: number }).longitude, (point as { latitude: number }).latitude]
}

/** Great-circle distance, so it is a lower bound for the distance actually travelled. */
export function getDistanceKm(from: LngLatLike, to: LngLatLike) {
  const [fromLongitude, fromLatitude] = toCoordinates(from)
  const [toLongitude, toLatitude] = toCoordinates(to)
  const toRadians = (degrees: number) => (degrees * Math.PI) / 180
  const latitudeDelta = toRadians(toLatitude - fromLatitude)
  const longitudeDelta = toRadians(toLongitude - fromLongitude)
  const a =
    Math.sin(latitudeDelta / 2) ** 2 +
    Math.cos(toRadians(fromLatitude)) *
      Math.cos(toRadians(toLatitude)) *
      Math.sin(longitudeDelta / 2) ** 2

  return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(a))
}

// A flight's arc gets a point every this many kilometres, up to the most below, and none
// under the shortest: there it can't be told from a straight line.
const ARC_STEP_KM = 50
const ARC_MAX_POINTS = 128
const ARC_MIN_KM = 100

/**
 * The great circle from `from` to `to`, ends included: the way a plane flies, drawn as an
 * arc on a flat map. Longitudes run on past ±180 rather than wrapping, so the line never
 * jumps across the map.
 */
export function getGreatCircle(from: LngLatLike, to: LngLatLike): Coordinates[] {
  const start = toCoordinates(from)
  const end = toCoordinates(to)
  const distance = getDistanceKm(start, end)

  if (distance < ARC_MIN_KM) {
    return [start, end]
  }

  const toVector = ([longitude, latitude]: Coordinates) => {
    const lambda = (longitude * Math.PI) / 180
    const phi = (latitude * Math.PI) / 180
    return [Math.cos(phi) * Math.cos(lambda), Math.cos(phi) * Math.sin(lambda), Math.sin(phi)]
  }
  const a = toVector(start)
  const b = toVector(end)
  const angle = distance / EARTH_RADIUS_KM
  const steps = Math.min(Math.ceil(distance / ARC_STEP_KM), ARC_MAX_POINTS)
  const line: Coordinates[] = [start]
  let previous = start[0]

  for (let step = 1; step < steps; step += 1) {
    const t = step / steps
    const s = Math.sin((1 - t) * angle) / Math.sin(angle)
    const u = Math.sin(t * angle) / Math.sin(angle)
    const [x, y, z] = a.map((value, index) => s * value + u * b[index]!) as [number, number, number]
    const latitude = (Math.atan2(z, Math.hypot(x, y)) * 180) / Math.PI
    let longitude = (Math.atan2(y, x) * 180) / Math.PI

    // Keep each point beside the one before, across the antimeridian too.
    longitude += Math.round((previous - longitude) / 360) * 360
    previous = longitude
    line.push([Number(longitude.toFixed(5)), Number(latitude.toFixed(5))])
  }

  line.push([end[0] + Math.round((previous - end[0]) / 360) * 360, end[1]])

  return line
}

/** Which way `to` lies from `from` as a flat map lays them out, in degrees from north. */
export function getHeading(from: Coordinates, to: Coordinates) {
  const mercatorY = ([, latitude]: Coordinates) =>
    Math.log(Math.tan(Math.PI / 4 + (latitude * Math.PI) / 360))

  // Mercator's y grows northwards here, as latitude does.
  return (
    (Math.atan2(((to[0] - from[0]) * Math.PI) / 180, mercatorY(to) - mercatorY(from)) * 180) /
    Math.PI
  )
}

/** The turn from `from` to `to` the short way round, in degrees between -180 and 180. */
export function getTurn(from: number, to: number) {
  return ((((to - from) % 360) + 540) % 360) - 180
}
