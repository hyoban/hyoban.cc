import mapboxgl, { type Map as MapboxMap } from 'mapbox-gl'
import { formatDateRange } from '../format.ts'
import { getPeriodKey, overlapsPeriod, type Period } from '../map/period.ts'
import { getFramingPitch, getUnderLabels } from '../map/basemap.ts'
import { bringIntoClearArea, needsFraming, planOnMap } from '../map/clear-area.ts'
import type { Messages } from '../messages.ts'
import { TRIP_FRAME_MAX_ZOOM } from '../static-map.ts'
import { createPopupContent, MAP_POPUP_CLASS } from './dom.ts'
import type { RideSummary, TripSummary } from './types.ts'

// Every trip's route on the overview map, as the way into its playback: pointing at a
// route lifts it above the others for a moment; clicking it picks it, keeping it lifted
// and named, and clicking it again opens the trip. The trip list picks trips the same
// way, the two sharing what's picked.
//
// Opening a trip, the other routes fade away at once while the opened one stays a
// moment longer, so the eye follows it as the camera flies in and the trip's own route
// takes its place. Closing, the trip's route stays put while the player's layers go
// and relaxes into the others as they come back.
//
// Under the trips' routes, the rides no trip draws (`RideSummary`) are drawn the same way.
// They have no name and can't be picked, so they step back with the other routes.

const PREFIX = 'trip-map-overview-'
// One source for every ride no trip draws, under the trips' routes.
const RIDES = `${PREFIX}rides`
// The second layer of a trip's route, its ferries and flights.
const STRAIGHT_SUFFIX = '-straight'
// How far apart, in degrees, the points added along a ferry or a flight are.
const DENSIFY_STEP = 0.25
// How far from a route, in pixels, a pointer or a finger still hits it.
const HIT_RADIUS = { mouse: 10, touch: 22 }
// Room kept around a route brought into view for a focused trip link.
const REVEAL_PADDING = 64
const ALL_SIDES = {
  bottom: REVEAL_PADDING,
  left: REVEAL_PADDING,
  right: REVEAL_PADDING,
  top: REVEAL_PADDING,
}
const FRAME_DURATION = 800
// Drawn in its year's colour at one width: a lifted route stands out by the others stepping
// back, never by growing thicker.
const BASE = { opacity: 0.85, width: 2.5 }
const DIMMED = { opacity: 0.2, width: 2.5 }
const LIFTED = { opacity: 1, width: 2.5 }
// The width the trip player draws its route at, so the two meet without a jump.
const PLAYING = { opacity: 1, width: 2.5 }
const HOVER = 160
const LEAVE = 280
const LINGER = { delay: 480, duration: 640 }
const RETURN = 640

type Look = { opacity: number; width: number }

export function createTripOverview({
  getInk,
  getMap,
  messages,
  onHighlight,
  onPick,
  onSelect,
  reducedMotion,
  rides = [],
  signal,
  trips,
}: {
  getInk: () => string
  getMap: () => MapboxMap | undefined
  messages: Messages
  /** A route was lifted, a hint its trip may be opened next. */
  onHighlight?: (id: string) => void
  /** A route was picked on the map, or let go of. */
  onPick?: (id: string | undefined) => void
  onSelect: (id: string) => void
  reducedMotion: MediaQueryList
  /** The rides no trip draws. */
  rides?: readonly RideSummary[]
  signal: AbortSignal
  trips: readonly TripSummary[]
}) {
  // The trip being played; its route and the others are hidden meanwhile.
  let activeId: string | undefined
  let highlightedId: string | undefined
  // The trip picked, lifted while nothing else is pointed at, and where it was clicked.
  let pickedId: string | undefined
  let pickedAt: mapboxgl.LngLatLike | undefined
  // Whether the picked trip is played along as its sidebar is read: the routes give way
  // to its own, drawn as the player draws it, as they do while it plays.
  let pickedRead = false
  // The year or month picked: only the trips under way then are on the map.
  let period: Period | undefined
  // Whether every route is drawn, or only the one lifted.
  let routesShown = true
  // The popup's trip and whether it says to click again, to fill it only on a change.
  let popupKey: string | undefined
  let watched: MapboxMap | undefined
  // What last pressed or moved over the map. A tap also sends the mouse events of a
  // click, which mustn't count as pointing.
  let pointerType = 'mouse'
  // Cancels the second half of a two-step change, waiting on a timer or a frame.
  let settle: (() => void) | undefined
  // Styled like the trip's place labels (see index.css), above the pointer.
  const popup = new mapboxgl.Popup({
    anchor: 'bottom',
    className: MAP_POPUP_CLASS,
    closeButton: false,
    closeOnClick: false,
    focusAfterOpen: false,
    offset: 14,
  })
  const tripsById = new Map(trips.map((trip) => [trip.id, trip]))
  // Each trip's route as one line, to frame it and to find its middle.
  const lines = new Map(
    trips.map((trip) => [trip.id, trip.segments.flatMap((segment) => segment.line)]),
  )
  const tripIdsByLayer = new Map(
    trips.flatMap((trip) => [
      [`${PREFIX}${trip.id}`, trip.id],
      [`${PREFIX}${trip.id}${STRAIGHT_SUFFIX}`, trip.id],
    ]),
  )
  const layerIds = [...tripIdsByLayer.keys()]

  function isShown(id: string) {
    const trip = tripsById.get(id)
    return trip !== undefined && (!period || overlapsPeriod(trip.start, trip.end, period))
  }

  function getLook(id: string): Look {
    if (activeId || pickedRead) {
      return { opacity: 0, width: PLAYING.width }
    }

    if (!isShown(id) || (!routesShown && id !== highlightedId)) {
      return { opacity: 0, width: BASE.width }
    }

    if (!highlightedId) {
      return BASE
    }

    return id === highlightedId ? LIFTED : DIMMED
  }

  /** The rides' look: as a route not lifted, or gone with the others. */
  function getRidesLook(): Look {
    if (activeId || pickedRead || !routesShown) {
      return { opacity: 0, width: BASE.width }
    }

    return highlightedId ? DIMMED : BASE
  }

  /** Leaves only the rides that run into the period picked, if any. */
  function getRidesFilter(straight: boolean): mapboxgl.FilterSpecification {
    const kind: mapboxgl.FilterSpecification = straight
      ? ['get', 'straight']
      : ['!', ['get', 'straight']]

    if (!period) {
      return kind
    }

    const key = getPeriodKey(period)

    return [
      'all',
      kind,
      ['<=', ['slice', ['get', 'start'], 0, key.length], key],
      ['>=', ['slice', ['get', 'end'], 0, key.length], key],
    ]
  }

  function paint(id: string, look: Look, transition: { delay?: number; duration: number }) {
    const map = getMap()
    const timing = {
      delay: 0,
      ...transition,
      duration: reducedMotion.matches ? 0 : transition.duration,
    }

    for (const layerId of [`${PREFIX}${id}`, `${PREFIX}${id}${STRAIGHT_SUFFIX}`]) {
      if (!map?.getLayer(layerId)) {
        continue
      }

      map.setPaintProperty(layerId, 'line-opacity-transition', timing)
      map.setPaintProperty(layerId, 'line-width-transition', timing)
      map.setPaintProperty(layerId, 'line-opacity', look.opacity)
      map.setPaintProperty(layerId, 'line-width', look.width)
    }
  }

  function paintAll(duration: number) {
    paintRides(duration)

    for (const trip of trips) {
      paint(trip.id, getLook(trip.id), { duration })
    }
  }

  function paintRides(duration: number) {
    if (rides.length > 0) {
      paint('rides', getRidesLook(), { duration })
    }
  }

  /** Adds the rides' lines under the trips' routes, unless they're there already. */
  function addRides(map: MapboxMap, under: ReturnType<typeof getUnderLabels>) {
    if (rides.length === 0 || map.getSource(RIDES)) {
      return
    }

    const { beforeId, slot } = under
    const look = getRidesLook()
    const paint = {
      'line-color': ['coalesce', ['get', 'color'], getInk()] as mapboxgl.ExpressionSpecification,
      'line-emissive-strength': 1,
      'line-opacity': look.opacity,
      'line-width': look.width,
    }

    map.addSource(RIDES, {
      data: {
        // Oldest first, so the latest is drawn on top where they cross.
        features: rides.toReversed().flatMap((ride) =>
          ride.segments.map((segment) => ({
            geometry: {
              coordinates: segment.straight ? densify(segment.line) : segment.line,
              type: 'LineString' as const,
            },
            properties: {
              ...(ride.color ? { color: ride.color } : {}),
              end: ride.end,
              start: ride.start,
              straight: segment.straight,
            },
            type: 'Feature' as const,
          })),
        ),
        type: 'FeatureCollection',
      },
      type: 'geojson',
    })
    map.addLayer(
      {
        filter: getRidesFilter(false),
        id: RIDES,
        layout: { 'line-cap': 'round', 'line-join': 'round' },
        paint,
        source: RIDES,
        type: 'line',
        ...(slot && { slot }),
      },
      beforeId,
    )
    map.addLayer(
      {
        filter: getRidesFilter(true),
        id: `${RIDES}${STRAIGHT_SUFFIX}`,
        layout: { 'line-cap': 'round' },
        paint: { ...paint, 'line-dasharray': [0, 2] },
        source: RIDES,
        type: 'line',
        ...(slot && { slot }),
      },
      beforeId,
    )
  }

  /** Adds the routes unless they're there already, also after the style changes. */
  function add() {
    const map = getMap()

    if (!map) {
      return
    }

    // Under the map's own place names, so the routes don't strike through them.
    const under = getUnderLabels(map)
    const { beforeId, slot } = under

    addRides(map, under)

    if (trips.length === 0 || map.getSource(`${PREFIX}${trips[0]!.id}`)) {
      watch(map)
      return
    }

    // Oldest first, so the latest trip's route is drawn on top where routes cross.
    for (const trip of trips.toReversed()) {
      const id = `${PREFIX}${trip.id}`
      const look = getLook(trip.id)
      const paint = {
        'line-color': trip.color ?? getInk(),
        // Unlit, the same colour by day and by night.
        'line-emissive-strength': 1,
        'line-opacity': look.opacity,
        'line-width': look.width,
      }

      map.addSource(id, {
        data: {
          features: trip.segments.map((segment) => ({
            geometry: {
              coordinates: segment.straight ? densify(segment.line) : segment.line,
              type: 'LineString' as const,
            },
            properties: { straight: segment.straight },
            type: 'Feature' as const,
          })),
          type: 'FeatureCollection',
        },
        type: 'geojson',
      })
      map.addLayer(
        {
          filter: ['!', ['get', 'straight']],
          id,
          layout: { 'line-cap': 'round', 'line-join': 'round' },
          paint,
          source: id,
          type: 'line',
          ...(slot && { slot }),
        },
        beforeId,
      )
      map.addLayer(
        {
          filter: ['get', 'straight'],
          id: `${id}${STRAIGHT_SUFFIX}`,
          // Dotted, round dots apart, as MapKit draws a flight or a ferry.
          layout: { 'line-cap': 'round' },
          paint: { ...paint, 'line-dasharray': [0, 2] },
          source: id,
          type: 'line',
          ...(slot && { slot }),
        },
        beforeId,
      )
    }

    watch(map)
  }

  function isTouch() {
    return pointerType !== 'mouse'
  }

  function getTripAt(point: mapboxgl.Point) {
    const map = getMap()

    if (activeId || pickedRead || !map) {
      return undefined
    }

    const layers = layerIds.filter((id) => {
      const tripId = tripIdsByLayer.get(id)!
      return map.getLayer(id) && isShown(tripId) && (routesShown || tripId === pickedId)
    })
    const radius = isTouch() ? HIT_RADIUS.touch : HIT_RADIUS.mouse
    const box: [mapboxgl.PointLike, mapboxgl.PointLike] = [
      [point.x - radius, point.y - radius],
      [point.x + radius, point.y + radius],
    ]
    // Topmost first, which is the latest trip where routes cross.
    const feature = layers.length > 0 ? map.queryRenderedFeatures(box, { layers })[0] : undefined
    const id = feature?.layer ? tripIdsByLayer.get(feature.layer.id) : undefined

    return id ? tripsById.get(id) : undefined
  }

  function watch(map: MapboxMap) {
    if (watched === map) {
      return
    }

    watched = map

    const notePointer = (event: PointerEvent) => {
      pointerType = event.pointerType
    }

    map.getCanvasContainer().addEventListener('pointerdown', notePointer, { capture: true, signal })
    map.getCanvasContainer().addEventListener('pointermove', notePointer, { capture: true, signal })
    map.on('mousemove', (event) => {
      if (isTouch()) {
        return
      }

      // A place's dot sits over the routes with a name of its own: pointing at it names
      // the place, not the route running under it.
      const target = event.originalEvent.target
      const overPlace = target instanceof Element && target.closest('.mapboxgl-marker')
      const trip = overPlace ? undefined : getTripAt(event.point)

      map.getCanvas().style.cursor = trip ? 'pointer' : ''
      highlight(trip?.id, event.lngLat)
    })
    map.on('mouseout', () => {
      if (!isTouch()) {
        highlight(undefined)
      }
    })
  }

  /** Picks a trip, or lets go of the one picked; `at` is where its name shows. */
  function pick(id: string | undefined, at?: mapboxgl.LngLatLike) {
    if (id === pickedId) {
      return
    }

    pickedId = activeId ? undefined : id
    pickedAt = at
    highlight(undefined)
    onPick?.(pickedId)
  }

  /**
   * Lifts a route above the others, with its name by `at` or by the route's middle;
   * none lifts the picked one, if any.
   */
  function highlight(id: string | undefined, at?: mapboxgl.LngLatLike) {
    const map = getMap()

    if (!id && pickedId) {
      id = pickedId
      at = pickedAt
    }

    const trip = id ? tripsById.get(id) : undefined

    if (!trip || activeId || pickedRead || !map) {
      popupKey = undefined
      popup.remove()
    } else {
      const line = lines.get(trip.id)!
      const middle = line[Math.floor(line.length / 2)]!

      popup.setLngLat(at ?? middle)

      const hint = trip.id === pickedId ? messages.tapAgainToPlay : undefined

      if (popupKey !== `${trip.id}:${hint}`) {
        popupKey = `${trip.id}:${hint}`
        popup.setDOMContent(
          createPopupContent({
            hint,
            meta: formatDateRange(trip.start, trip.end, messages.locale),
            title: trip.title,
          }),
        )
      }

      if (!popup.isOpen()) {
        popup.addTo(map)
      }
    }

    const next = activeId ? undefined : trip?.id

    if (next !== highlightedId) {
      highlightedId = next
      paintAll(HOVER)

      if (next) {
        onHighlight?.(next)
      }
    }
  }

  /**
   * The trip under a click on the map, if any: opens it if it's picked, or picks it.
   * A click off the routes lets go of the picked one. Reports whether the click was a
   * trip's.
   */
  function click(point: mapboxgl.Point, at: mapboxgl.LngLat) {
    const trip = getTripAt(point)

    if (trip && trip.id === pickedId) {
      onSelect(trip.id)
    } else {
      pick(trip?.id, at)
    }

    return Boolean(trip)
  }

  /**
   * Brings a trip's whole route into view, if part of it is off the map or under what
   * `padding` keeps clear of, moving as little as it takes.
   */
  function reveal(id: string, padding: Required<mapboxgl.PaddingOptions> = ALL_SIDES) {
    const map = getMap()
    const line = lines.get(id) ?? []

    if (!map || activeId || line.length === 0) {
      return
    }

    bringIntoClearArea(map, line, padding, planOnMap(map, line, padding), getDuration(500))
  }

  /**
   * Shows a trip's route in what `padding` leaves of the map: left as it is if it's in
   * view there and not too small, brought in as little as it takes if part of it is,
   * and flown to, filling it, if none is or it's too small to make out. `lean` flies to
   * it all the same, to lean back over a route the map opened on flat.
   */
  function frame(
    id: string,
    padding: Required<mapboxgl.PaddingOptions>,
    { lean = false }: { lean?: boolean } = {},
  ) {
    const map = getMap()
    const line = lines.get(id) ?? []

    if (!map || activeId || line.length === 0) {
      return
    }

    const plan = planOnMap(map, line, padding)

    // Too small to make out, but already as close as framing would go: left as it is too.
    if (
      !lean &&
      (!needsFraming(plan) || (plan.kind !== 'away' && map.getZoom() >= TRIP_FRAME_MAX_ZOOM))
    ) {
      bringIntoClearArea(map, line, padding, plan, getDuration(500))
      return
    }

    const bounds = new mapboxgl.LngLatBounds()

    for (const coordinates of line) {
      bounds.extend(coordinates)
    }

    map.fitBounds(bounds, {
      duration: getDuration(FRAME_DURATION),
      maxZoom: TRIP_FRAME_MAX_ZOOM,
      padding,
      pitch: getFramingPitch(map, bounds, { maxZoom: TRIP_FRAME_MAX_ZOOM, padding }),
    })
  }

  function getDuration(duration: number) {
    return reducedMotion.matches ? 0 : duration
  }

  /** Hides the routes as trip `id` opens, its own route staying a moment longer. */
  function hide(id: string) {
    if (activeId === id) {
      return
    }

    settle?.()
    activeId = id
    highlightedId = undefined
    pickedId = undefined
    popupKey = undefined
    popup.remove()

    const map = getMap()

    if (map) {
      map.getCanvas().style.cursor = ''
    }

    paintRides(LEAVE)

    for (const trip of trips) {
      if (trip.id === id) {
        paint(trip.id, PLAYING, { duration: HOVER })
      } else {
        paint(trip.id, getLook(trip.id), { duration: LEAVE })
      }
    }

    const timer = setTimeout(() => {
      settle = undefined
      paint(id, getLook(id), { duration: LINGER.duration })
    }, LINGER.delay)

    settle = () => {
      clearTimeout(timer)
      settle = undefined
    }
  }

  /** Brings the routes back as the playing trip closes. */
  function show() {
    const previousId = activeId

    if (!previousId) {
      return
    }

    settle?.()
    activeId = undefined

    const map = getMap()

    // The trip's route takes the place of the player's at once; once that has been
    // drawn, it eases into the others as they fade in.
    paint(previousId, PLAYING, { duration: 0 })

    if (!map) {
      paintAll(RETURN)
      return
    }

    const frame = () => {
      settle = undefined
      paintAll(RETURN)
    }

    settle = () => {
      map.off('render', frame)
      settle = undefined
    }
    map.once('render', frame)
    map.triggerRepaint()
  }

  signal.addEventListener('abort', () => {
    settle?.()
    popup.remove()
  })

  return {
    add,
    click,
    frame,
    hide,
    highlight,
    pick,
    /** The trip picked, if any. */
    get pickedId() {
      return pickedId
    },
    reveal,
    /** Hides the routes while the picked trip is played along in its sidebar, or not. */
    setPickedRead(read: boolean) {
      if (read !== pickedRead) {
        pickedRead = read
        highlight(undefined)
        paintAll(HOVER)
      }
    },
    /** Draws every trip's route, or only the one picked or pointed at. */
    setRoutesShown(shown: boolean) {
      if (shown !== routesShown) {
        routesShown = shown
        paintAll(HOVER)
      }
    },
    /** Leaves only the routes of the trips under way in `next` on the map, or every one. */
    setPeriod(next: Period | undefined) {
      period = next

      const map = getMap()

      for (const straight of [false, true]) {
        const id = `${RIDES}${straight ? STRAIGHT_SUFFIX : ''}`

        if (map?.getLayer(id)) {
          map.setFilter(id, getRidesFilter(straight))
        }
      }

      if (pickedId && !isShown(pickedId)) {
        pick(undefined)
      } else {
        highlight(undefined)
      }

      paintAll(HOVER)
    },
    show,
  }
}

/**
 * A straight leg with points every so often along it. On the globe, Mapbox stretches
 * the dashes of a long line with only its two ends until it looks solid.
 */
function densify(line: readonly [number, number][]) {
  const dense: [number, number][] = []

  for (const [index, [x2, y2]] of line.entries()) {
    const previous = line[index - 1]

    if (previous) {
      const [x1, y1] = previous
      const steps = Math.ceil(Math.hypot(x2 - x1, y2 - y1) / DENSIFY_STEP)

      for (let step = 1; step < steps; step += 1) {
        dense.push([x1 + ((x2 - x1) * step) / steps, y1 + ((y2 - y1) * step) / steps])
      }
    }

    dense.push([x2, y2])
  }

  return dense
}
