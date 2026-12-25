import { isMomentShown, type MomentRecord } from '@hyoban/data-spec'
import { escapeHtml, getTextLang, isInTrip } from '@hyoban/trip-map'
import { SITE_URL } from './consts.ts'
import { getDataRoot, readMomentRecords, readPlaces, readTripRecords } from './data/store.ts'
import { formatRecordDate } from './moments/record-date.ts'
import { getMediaStill, getStandaloneLink, renderStill, type MdNode } from './record-embed.ts'

// A paragraph that is only a link to a Moment, like `[海上日出](/m/<uid>/)`, becomes a card of its
// words and photos. As with a trip's covers, the photos sit outside any link so Telegram's
// Instant View keeps them, and the caption's link is stretched over the card in CSS.
//
// One without a page (private, planned, deleted or mistyped) leaves the link's words with a
// warning, not a failed build: records change on the phone, which mustn't stop a deploy.

const MOMENT_PATH = /^\/m\/([\w-]+)\/?$/
const SHOWN_MEDIA = 3
// Inside the card's padding, in the 40rem article column.
const SINGLE_SIZES = '(min-width: 42rem) 38rem, calc(100vw - 4rem)'
const GRID_SIZES = '(min-width: 42rem) 19rem, calc((100vw - 4rem) / 2)'

/** `root` is the records' directory, the build's own by default. */
export function remarkMomentEmbeds(options: { root?: string } = {}) {
  let getCard: ((id: string) => string | undefined) | undefined

  return (tree: MdNode) => {
    // Read once a post is rendered: the build says where the records are after this is set up.
    replaceMomentLinks(tree, (id) => {
      getCard ??= readCards(options.root ?? getDataRoot())
      return getCard(id)
    })
  }
}

function replaceMomentLinks(node: MdNode, getCard: (id: string) => string | undefined) {
  for (const [index, child] of (node.children ?? []).entries()) {
    const link = getStandaloneLink(child)
    const id = link?.url && getMomentId(link.url)

    if (!link || !id) {
      replaceMomentLinks(child, getCard)
      continue
    }

    const card = getCard(id)

    if (!card) {
      console.warn(
        `A post embeds Moment "${id}", which has no public page: showing its link's words.`,
      )
    }

    node.children![index] = card
      ? { type: 'html', value: card }
      : { type: 'paragraph', children: link.children ?? [] }
  }
}

/** A Moment's id from its address, with the site's own in front as sharing copies it or without. */
function getMomentId(url: string) {
  const origin = new URL(SITE_URL).origin
  const path = url.startsWith(`${origin}/`) ? url.slice(origin.length) : url
  return MOMENT_PATH.exec(path)?.[1]?.toLowerCase()
}

/** Gives the card of a Moment with a page of its own, by its id. */
function readCards(root: string) {
  const places: Record<string, { name: string }> = readPlaces(root)
  const plans = readTripRecords(root)
    .filter((trip) => trip.planned)
    .map(({ start, end, startAt, endAt }) => ({
      start,
      end,
      ...(startAt === undefined ? {} : { startAt }),
      ...(endAt === undefined ? {} : { endAt }),
    }))
  const records = new Map(
    readMomentRecords(root).map(({ record }) => [record.uid.toLowerCase(), record]),
  )

  return (id: string) => {
    const record = records.get(id)

    // Only the Moments that `getMoments` gives pages to.
    if (
      !record ||
      !isMomentShown(record) ||
      record.planned ||
      plans.some((trip) => isInTrip(trip, record.occurredAt))
    ) {
      return undefined
    }

    return renderCard(
      record,
      record.places.flatMap((place) => places[place]?.name ?? []),
    )
  }
}

function renderCard(record: MomentRecord, places: string[]) {
  const href = `/m/${record.uid.toLowerCase()}/`
  const date = escapeHtml(formatRecordDate(record.occurredAt, places))
  return `<figure class="moment-embed">${renderWords(record.text)}${renderMedia(record.media)}<figcaption><a href="${href}">${date}</a></figcaption></figure>`
}

/** The words as written, their line breaks in markup so a feed keeps them too. */
function renderWords(text: string) {
  if (!text.trim()) return ''

  const paragraphs = text
    .trim()
    .split(/\n{2,}/)
    .map((paragraph) => `<p>${escapeHtml(paragraph).replaceAll('\n', '<br>')}</p>`)

  return `<blockquote${getTextLang(text) ? ' lang="en"' : ''}>${paragraphs.join('')}</blockquote>`
}

function renderMedia(media: MomentRecord['media']) {
  const stills = media.flatMap((item) => {
    const still = getMediaStill(item)
    return still?.sources.length ? [{ item, still }] : []
  })

  if (stills.length === 0) return ''

  const shown = stills.slice(0, SHOWN_MEDIA)
  const more = stills.length - shown.length
  const items = shown.map(({ item, still }, index) => {
    const image = renderStill(still, item.alt, shown.length === 1 ? SINGLE_SIZES : GRID_SIZES)
    const play =
      item.type === 'video'
        ? '<span class="moment-embed__play"><span class="i-lucide-play" aria-hidden="true"></span><span class="sr-only">视频</span></span>'
        : ''
    const rest =
      more > 0 && index === shown.length - 1
        ? `<span class="moment-embed__more">+${more}</span>`
        : ''
    const ratio =
      shown.length === 1 ? ` style="--ratio: ${(still.width / still.height).toFixed(4)}"` : ''
    return `<div class="moment-embed__item"${ratio}>${image}${play}${rest}</div>`
  })

  return `<div class="moment-embed__media moment-embed__media--${shown.length}">${items.join('')}</div>`
}
