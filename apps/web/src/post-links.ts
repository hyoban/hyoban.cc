import { SITE_URL } from './consts.ts'

const MOMENT_PATH = /^\/m\/([\w-]+)\/?$/
// A trip by its id, or its year and the rest of it.
const TRIP_PATH = /^\/trip\/(?:(\d{4})\/)?([\w-]+)\/?$/
// A trip's playback, from its start or from a stop.
const TRIP_PLAY_PATH = /^(\/trip\/.+)\/play(?:\/[\w-]+)?\/?$/
// A year's review, the map, whole or narrowed to a year or a month, and the use page.
const PAGE_PATH = /^\/(\d{4}|map(?:\/\d{4}(?:\/\d{2})?)?|use)\/?(?:#.*)?$/
// A post by its link, or a heading in it. The site's other pages read the same.
const POST_PATH = /^\/([\w-]+)\/?(?:#.*)?$/
// A Bilibili video, user or post, whatever its address has after the id.
const BILIBILI_URL =
  /^https?:\/\/(?:(?:www\.|m\.)?bilibili\.com\/(?:(video)\/(av\d+|BV[0-9A-Za-z]{10})|(opus)\/(\d+))|(space)\.bilibili\.com\/(\d+))\/?(?:[?#].*)?$/
// A GitHub user, a repository or a folder in it, or an issue or pull request; not a file in it.
const GITHUB_URL =
  /^https?:\/\/github\.com\/([\w-]+)(?:\/([\w.-]+)(?:\/(?:issues|pull)\/(\d+)|\/tree\/[^?#]+)?)?\/?(?:[?#].*)?$/
const YOUTUBE_URL =
  /^https?:\/\/(?:youtu\.be\/|(?:www\.|m\.)?youtube\.com\/watch\?(?:[^#]*&(?:amp;)?)?v=)([\w-]{11})(?:[?&#].*)?$/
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

/** A page on another site from its address, as link-previews.json keeps it. */
function getRecordedKey(url: string) {
  const sites = { bilibili: BILIBILI_URL, github: GITHUB_URL, youtube: YOUTUBE_URL }
  for (const [site, pattern] of Object.entries(sites)) {
    const match = pattern.exec(url)
    if (match) return [site, ...match.slice(1).filter(Boolean)].join('/')
  }
  return undefined
}

/** What a link's preview is kept by: the Moment, trip, post or page of the site it names, or the page on another site. */
export function getPreviewKey(url: string) {
  const moment = getMomentId(url)
  if (moment) return `m/${moment}`
  // A trip's playback shows the trip.
  const trip = getTripId(getSitePath(url).replace(TRIP_PLAY_PATH, '$1/'))
  if (trip) return `trip/${trip}`
  const page = PAGE_PATH.exec(getSitePath(url))?.[1]
  if (page) return `page/${page}`
  const recorded = getRecordedKey(url)
  if (recorded) return recorded
  const post = POST_PATH.exec(getSitePath(url))?.[1]
  return post && `post/${post}`
}

/** The Moments, trips, posts, and the site's and other sites' pages a rendered post links to in its sentences, not those of its cards. */
export function getPreviewKeys(html: string) {
  const keys = [...html.replaceAll(EMBEDS, '').matchAll(LINKS)].flatMap(
    ([, href]) => getPreviewKey(href!) ?? [],
  )
  return [...new Set(keys)]
}

type Box = { bottom: number; left: number; right: number; top: number }
type Size = { height: number; width: number }

export type PreviewSide = 'bottom' | 'top'
export type PreviewDirection = 'down' | 'left' | 'right' | 'up'

export type PreviewPlacement = {
  /** Y coordinate of the edge facing the link: top when below, bottom when above. */
  anchorY: number
  left: number
  /** Horizontal transform-origin inside the card, pointed at the link's center. */
  originX: number
  side: PreviewSide
  top: number
}

export type PreviewSwitch = {
  direction: PreviewDirection | undefined
  morph: boolean
}

const GAP = 6
const EDGE = 16
const ORIGIN_INSET = 16
const MORPH_MAX_DISTANCE = 440
const DIRECTION_TOLERANCE = 8

/**
 * Where a link's preview goes in the window: below the link, or above it when only there does
 * it fit, never past the sides, with its transform-origin aimed at the link.
 */
export function placePreview(link: Box, card: Size, viewport: Size): PreviewPlacement {
  const below = link.bottom + GAP
  const above = link.top - GAP - card.height
  const fitsBelow = below + card.height + EDGE <= viewport.height
  const side: PreviewSide = fitsBelow || above < EDGE ? 'bottom' : 'top'
  const left = Math.max(EDGE, Math.min(link.left, viewport.width - EDGE - card.width))
  const centerX = (link.left + link.right) / 2
  const inset = Math.min(ORIGIN_INSET, card.width / 2)
  const originX = Math.round(Math.max(inset, Math.min(centerX - left, card.width - inset)))

  return {
    anchorY: side === 'bottom' ? below : link.top - GAP,
    left,
    originX,
    side,
    top: side === 'bottom' ? below : above,
  }
}

/**
 * Whether switching from one link to another should glide the shared preview card and which way
 * the new content arrives from. Far jumps and side flips reopen in place rather than crossing the
 * page or the sentence being read.
 */
export function getPreviewSwitch(
  from: Box,
  to: Box,
  fromSide: PreviewSide,
  toSide: PreviewSide,
): PreviewSwitch {
  const dx = (to.left + to.right) / 2 - (from.left + from.right) / 2
  const dy = (to.top + to.bottom) / 2 - (from.top + from.bottom) / 2
  if (fromSide !== toSide || Math.hypot(dx, dy) > MORPH_MAX_DISTANCE) {
    return { direction: undefined, morph: false }
  }

  if (Math.abs(dx) >= Math.abs(dy)) {
    if (Math.abs(dx) <= DIRECTION_TOLERANCE) return { direction: undefined, morph: true }
    return { direction: dx > 0 ? 'right' : 'left', morph: true }
  }

  if (Math.abs(dy) <= DIRECTION_TOLERANCE) return { direction: undefined, morph: true }
  return { direction: dy > 0 ? 'down' : 'up', morph: true }
}
