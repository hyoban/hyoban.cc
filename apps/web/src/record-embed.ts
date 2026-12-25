import type { MomentRecord } from '@hyoban/data-spec'
import { escapeHtml, getTextLang } from '@hyoban/trip-map'
import { getAssetUrl, getFrameSources, getResizedSources } from './asset-url.ts'

// What a post's embedded records share (trip-covers.ts, moment-embeds.ts): finding a link that
// stands alone in its paragraph, and drawing a record's photos as plain images.

export type MdNode = { type: string; children?: MdNode[]; url?: string; value?: string }

/** The link that is all a paragraph holds. */
export function getStandaloneLink(node: MdNode) {
  if (node.type !== 'paragraph') {
    return undefined
  }

  const children = (node.children ?? []).filter(
    (child) => child.type !== 'text' || child.value?.trim() !== '',
  )

  return children.length === 1 && children[0]!.type === 'link' ? children[0] : undefined
}

export function getText(node: MdNode): string {
  return node.value ?? (node.children ?? []).map(getText).join('')
}

/**
 * A record's photo, its sizes and its dimensions: a photo or live photo's still, a video's
 * poster, or for a video the API kept, its first frame.
 */
export function getMediaStill(item: MomentRecord['media'][number] | undefined) {
  if (item?.type === 'video' && !item.published?.poster) {
    return item.published?.original && item.width && item.height
      ? {
          sources: getFrameSources(item.published.key, item.width),
          width: item.width,
          height: item.height,
        }
      : undefined
  }

  const still = item?.type === 'video' ? item.published?.poster : item?.published

  if (!still) {
    return undefined
  }

  return {
    sources: still.original
      ? getResizedSources(still)
      : [...still.variants, ...(still.width <= 1920 ? [still] : [])]
          .sort((first, second) => first.width - second.width)
          .map((source) => ({ src: getAssetUrl(source.key), width: source.width })),
    width: still.width,
    height: still.height,
  }
}

type MediaStill = NonNullable<ReturnType<typeof getMediaStill>>

export function renderStill(still: MediaStill, alt: string, sizes: string) {
  const { sources } = still
  const src = sources.find((source) => source.width >= 480) ?? sources.at(-1)!

  return `<img src="${escapeHtml(src.src)}" srcset="${escapeHtml(sources.map((source) => `${source.src} ${source.width}w`).join(', '))}" sizes="${sizes}" width="${still.width}" height="${still.height}" alt="${escapeHtml(alt)}"${getTextLang(alt) ? ' lang="en"' : ''} loading="lazy" decoding="async">`
}
