import { getSeed, SEED_PARAMETER } from './year-random.ts'

// A year review as pictures to share, drawn in the browser by modern-screenshot. As one
// long picture with the site's mark at the foot: on a phone the page as the phone lays it
// out, anything else the page loaded again out of sight at the narrowest wide layout, where
// the footprint and the days, which spread wider than the words on a big screen, keep to
// their column. Or as cards, one picture each, square for WeChat Moments' grid or 3:4 for
// Xiaohongshu: the review's own share cards (/<year>/share/, Review.astro with `cards`),
// loaded out of sight. The photos come from the image origin, which answers with
// Access-Control-Allow-Origin so the drawing can be read back. A phone hands the pictures
// to the share sheet; anything else saves them, cards as one ZIP. Loaded only once a picture
// is asked for (./year-share.ts), so none of it, nor modern-screenshot or fflate, weighs on
// the page's load.

// The most pixels one canvas may hold on iOS Safari; past it the drawing comes out blank.
const MAX_PIXELS = 16_000_000
const MAX_SCALE = 3
const PADDING = { x: 32, y: 48 }
const IMAGE_WAIT = 10_000
/** How wide a card is laid out (src/layouts/YearCardsLayout.astro), and drawn, in pixels. */
const CARD_WIDTH = 640
const CARD_PICTURE_WIDTH = 1080

export type Mode = 'long' | 'square' | 'portrait'

/**
 * The narrowest screen the page lays out wide for (40rem), with room for the wide
 * sections' margins (2rem) so they come out as wide as the words.
 */
const FRAME_WIDTH = 672
const CONTENT = '.site-page__main'

/** Starts `image` loading now if it waits to be scrolled to, and settles once it has. */
function load(image: HTMLImageElement) {
  image.loading = 'eager'
  if (image.complete) return Promise.resolve()
  return new Promise((resolve) => {
    image.addEventListener('load', resolve, { once: true })
    image.addEventListener('error', resolve, { once: true })
  })
}

/** `url` loaded out of sight, `width` wide, with this visit's seed for the same photos. */
async function openFrame(url: URL, width: number) {
  const frame = document.createElement('iframe')
  frame.setAttribute('aria-hidden', 'true')
  frame.tabIndex = -1
  Object.assign(frame.style, {
    position: 'fixed',
    top: '0',
    left: '-20000px',
    width: `${width}px`,
    height: '800px',
    border: '0',
    pointerEvents: 'none',
  })
  const loaded = new Promise((resolve) => frame.addEventListener('load', resolve, { once: true }))
  url.searchParams.set(SEED_PARAMETER, String(getSeed()))
  frame.src = url.href
  document.body.append(frame)
  await loaded
  const page = frame.contentDocument
  if (!page) {
    frame.remove()
    throw new Error('The page did not load to be drawn.')
  }
  // No scrollbar: where one takes room (Windows, or macOS set to show them always), the
  // column narrows by it while the wide sections, sized by 100vw, don't, and spill over.
  page.documentElement.style.setProperty('overflow', 'hidden')
  return { page, close: () => frame.remove() }
}

/** The page loaded again out of sight at FRAME_WIDTH, for its content's layout. */
async function openWide() {
  const { page, close } = await openFrame(new URL(location.href), FRAME_WIDTH)
  const content = page.querySelector<HTMLElement>(CONTENT)
  if (!content) {
    close()
    throw new Error('The page did not load to be drawn.')
  }
  return { content, close }
}

/** Waits for the photos in `root` to load, those waiting to be scrolled to as well, and fonts. */
async function settle(root: HTMLElement) {
  // The picture needs them all, but not one that never comes.
  await Promise.race([
    Promise.all([...root.querySelectorAll('img')].map(load)),
    new Promise((resolve) => setTimeout(resolve, IMAGE_WAIT)),
  ])
  await root.ownerDocument.fonts.ready
}

/** Whether `node` is an element matching `selector`, from this page or one in a frame. */
const matches = (node: Node, selector: string) =>
  node.nodeType === Node.ELEMENT_NODE && (node as Element).matches(selector)

/** Draws `content` on a canvas as sharp as one may be, with the site's mark at its foot. */
async function drawYear(content: HTMLElement) {
  const page = content.ownerDocument
  const root = page.documentElement
  root.classList.add('is-sharing')

  // Every section as the reader ends up seeing it, and every count at its total.
  for (const section of page.querySelectorAll('.year-section')) {
    section.classList.add('is-revealed')
  }
  const format = new Intl.NumberFormat('zh-CN')
  for (const value of page.querySelectorAll<HTMLElement>('.year-stats__value [data-value]')) {
    value.textContent = format.format(Number(value.dataset.value))
  }

  try {
    await settle(content)
    const { domToCanvas } = await import('modern-screenshot')
    const width = content.offsetWidth + PADDING.x * 2
    const height = content.offsetHeight + PADDING.y * 2
    const scale = Math.min(MAX_SCALE, Math.sqrt(MAX_PIXELS / (width * height)))
    return await domToCanvas(content, {
      width,
      height,
      scale,
      backgroundColor: getComputedStyle(page.body).backgroundColor,
      style: { margin: '0', padding: `${PADDING.y}px ${PADDING.x}px`, boxSizing: 'border-box' },
      filter: (node) => !matches(node, '[data-share-skip]'),
      // A photo the page showed may sit in the browser's cache from before it was allowed
      // to be read back, without the header that allows it: ask for it again.
      fetch: { requestInit: { cache: 'reload' } },
    })
  } finally {
    root.classList.remove('is-sharing')
  }
}

/** The review's share cards (`year`'s, or `life`), each drawn CARD_PICTURE_WIDTH wide. */
async function drawCards(mode: 'square' | 'portrait', year: string) {
  const url = new URL(`/${year}/share/`, location.href)
  url.searchParams.set('ratio', mode)
  const { page, close } = await openFrame(url, CARD_WIDTH)
  try {
    await settle(page.body)
    const { domToCanvas } = await import('modern-screenshot')
    const scale = CARD_PICTURE_WIDTH / CARD_WIDTH
    const canvases = []
    // One at a time: each holds its photos in memory while it's drawn.
    for (const card of page.querySelectorAll<HTMLElement>('.year-card')) {
      canvases.push(
        await domToCanvas(card, {
          // Half a pixel over, so the canvas, which takes the whole pixels of its size, comes
          // out 1440 tall at 3:4 rather than a hair under it.
          width: CARD_WIDTH,
          height: ((mode === 'portrait' ? 4 / 3 : 1) * CARD_PICTURE_WIDTH + 0.5) / scale,
          scale,
          backgroundColor: getComputedStyle(page.body).backgroundColor,
          fetch: { requestInit: { cache: 'reload' } },
        }),
      )
    }
    if (canvases.length === 0) throw new Error('The cards did not load to be drawn.')
    return { canvases, close }
  } catch (error) {
    close()
    throw error
  }
}

function toJpeg(canvas: HTMLCanvasElement) {
  return new Promise<Blob>((resolve, reject) =>
    canvas.toBlob(
      (blob) => (blob ? resolve(blob) : reject(new Error('The picture could not be encoded.'))),
      'image/jpeg',
      0.92,
    ),
  )
}

/**
 * Saves `files` through a link, for a browser without a share sheet to hand them to:
 * several as one ZIP named `name`, stored as they are, JPEGs not shrinking any further.
 */
export async function download(files: File[], name: string) {
  let file = files[0]!
  if (files.length > 1) {
    const { zipSync } = await import('fflate')
    const entries = await Promise.all(
      files.map(async (entry) => [entry.name, new Uint8Array(await entry.arrayBuffer())] as const),
    )
    const zip = zipSync(Object.fromEntries(entries), { level: 0 })
    file = new File([zip], name, { type: 'application/zip' })
  }
  const url = URL.createObjectURL(file)
  Object.assign(document.createElement('a'), { href: url, download: file.name }).click()
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
}

/** The pictures of the year review in `content`, as JPEG files named for `year`. */
export async function drawPictures(mode: Mode, content: HTMLElement, year: string) {
  const encode = (canvases: HTMLCanvasElement[]) =>
    Promise.all(
      canvases.map(async (canvas, index) => {
        const name = mode === 'long' ? `hyoban-${year}.jpg` : `hyoban-${year}-${index + 1}.jpg`
        return new File([await toJpeg(canvas)], name, { type: 'image/jpeg' })
      }),
    )
  if (mode !== 'long') {
    const { canvases, close } = await drawCards(mode, year)
    // Encoded before the frame goes: a canvas of its page draws nothing once it's gone.
    try {
      return await encode(canvases)
    } finally {
      close()
    }
  }
  const frame = innerWidth > FRAME_WIDTH ? await openWide() : undefined
  try {
    return await encode([await drawYear(frame?.content ?? content)])
  } finally {
    frame?.close()
  }
}
