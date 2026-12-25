import { SITE_URL } from './consts.ts'

const MOMENT_PATH = /^\/m\/([\w-]+)\/?$/
// A trip by its id, or its year and the rest of it.
const TRIP_PATH = /^\/trip\/(?:(\d{4})\/)?([\w-]+)\/?$/
// A post by its link, or a heading in it. The site's other pages read the same.
const POST_PATH = /^\/([\w-]+)\/?(?:#.*)?$/
const EMBEDS = /<figure class="(?:moment-embed|trip-covers)">[\s\S]*?<\/figure>/g
const LINKS = /<a\s[^>]*?href="([^"]+)"/g

/** An address's path on the site, whether or not the site's own is in front, as sharing copies it. */
function getSitePath(url: string) {
  const origin = new URL(SITE_URL).origin
  return url.startsWith(`${origin}/`) ? url.slice(origin.length) : url
}

/** A Moment's id from its address. */
export function getMomentId(url: string) {
  return MOMENT_PATH.exec(getSitePath(url))?.[1]?.toLowerCase()
}

/** A trip's id from its address, or the key an old address has; none for its playback. */
export function getTripId(url: string) {
  const match = TRIP_PATH.exec(getSitePath(url))
  return match ? (match[1] ? `${match[1]}-${match[2]}` : match[2]) : undefined
}

/** What a link's preview is kept by: the Moment, trip or post it names. */
export function getPreviewKey(url: string) {
  const moment = getMomentId(url)
  if (moment) return `m/${moment}`
  const trip = getTripId(url)
  if (trip) return `trip/${trip}`
  const post = POST_PATH.exec(getSitePath(url))?.[1]
  return post && `post/${post}`
}

/** The Moments, trips and posts a rendered post links to in its sentences, not those of its cards. */
export function getPreviewKeys(html: string) {
  const keys = [...html.replaceAll(EMBEDS, '').matchAll(LINKS)].flatMap(
    ([, href]) => getPreviewKey(href!) ?? [],
  )
  return [...new Set(keys)]
}

type Box = { bottom: number; left: number; top: number }
type Size = { height: number; width: number }

const GAP = 6
const EDGE = 16

/**
 * Where a link's preview goes in the window: below the link, or above it when only there does
 * it fit, and never past the sides.
 */
export function placePreview(link: Box, card: Size, viewport: Size) {
  const below = link.bottom + GAP
  const above = link.top - GAP - card.height
  const fitsBelow = below + card.height + EDGE <= viewport.height

  return {
    left: Math.max(EDGE, Math.min(link.left, viewport.width - EDGE - card.width)),
    top: fitsBelow || above < EDGE ? below : above,
  }
}
