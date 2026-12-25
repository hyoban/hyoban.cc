import { escapeHtml } from '@hyoban/trip-map'
import type { MomentRecord, TripRecord } from '@hyoban/data-spec'
import { readMomentRecords, readTripIds, readTripRecords } from './data/store.ts'
import {
  getMediaStill,
  getStandaloneLink,
  getText,
  renderStill,
  type MdNode,
} from './record-embed.ts'
import { getTripPath } from './trip-path.ts'

// A paragraph that is only a link to a trip, like `[国庆东北自驾](/trip/2026-national-day-road-trip/)`,
// becomes a grid of that trip's cover photos with the link below. The photos sit straight in the
// figure, not inside a link, so Telegram's automatic Instant View keeps them; the caption's link is
// stretched over the whole figure in CSS, so the photos still lead to the trip.

// A trip by its id, or its year and the rest of it; an id it once had leads to it too.
const TRIP_PATH = /^\/trip\/(?:(\d{4})\/)?([\w-]+)\/?$/
// Three columns in the 40rem article column, inside the body's 1rem side padding.
const COVER_SIZES = '(min-width: 42rem) 13rem, calc((100vw - 2rem) / 3)'

export function remarkTripCovers() {
  let trips: Map<string, TripRecord> | undefined
  let media: Map<string, MomentRecord['media'][number]> | undefined

  return (tree: MdNode) => {
    if (!trips) {
      // By its id on the site, and by its key, which old links name it by.
      const ids = readTripIds()
      trips = new Map()
      for (const trip of readTripRecords()) {
        const id = ids.get(trip.id) ?? trip.id
        const shown = { ...trip, id }
        trips.set(id, shown)
        trips.set(trip.id, shown)
      }
    }
    media ??= new Map(
      readMomentRecords().flatMap(({ record }) =>
        record.media.map((item) => [`${record.uid}/${item.uid}`, item] as const),
      ),
    )
    replaceTripLinks(tree, trips, media)
  }
}

function replaceTripLinks(
  node: MdNode,
  trips: Map<string, TripRecord>,
  media: Map<string, MomentRecord['media'][number]>,
) {
  for (const [index, child] of (node.children ?? []).entries()) {
    const link = getStandaloneLink(child)
    const match = link?.url ? TRIP_PATH.exec(link.url) : undefined
    const tripId = match && (match[1] ? `${match[1]}-${match[2]}` : match[2])

    if (!link || !tripId) {
      replaceTripLinks(child, trips, media)
      continue
    }

    const trip = trips.get(tripId)

    if (!trip) {
      throw new Error(`A post links to unknown trip "${tripId}".`)
    }

    node.children![index] = {
      type: 'html',
      value: renderCovers(trip, getTripPath(trip.id), getText(link) || trip.title, media),
    }
  }
}

function renderCovers(
  trip: TripRecord,
  href: string,
  caption: string,
  media: Map<string, MomentRecord['media'][number]>,
) {
  const images = trip.covers.map((cover) => {
    const item = media.get(`${cover.moment}/${cover.media}`)
    const still = getMediaStill(item)

    if (!item || !still) {
      throw new Error(`Cover ${cover.moment}/${cover.media} of trip "${trip.id}" has no photo.`)
    }

    return renderStill(still, item.alt, COVER_SIZES)
  })

  return `<figure class="trip-covers">${images.join('')}<figcaption><a href="${escapeHtml(href)}">${escapeHtml(caption)}</a></figcaption></figure>`
}
