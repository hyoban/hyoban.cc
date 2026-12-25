import { getPreviewKey, placePreview } from './post-links.ts'

// Shows the preview of a sentence's link to a Moment, trip or post (LinkPreviews.astro) while
// a mouse rests on it or the keyboard focuses it, where there is a mouse: a touch follows the link as ever. It listens
// on the document, once, so it carries over from page to page; one without previews has none.

const OPEN_DELAY = 150
// Long enough to cross the gap from the link to its preview.
const CLOSE_DELAY = 200
const FADE = 140

const desktop = matchMedia('(hover: hover) and (pointer: fine)')

let timer: ReturnType<typeof setTimeout> | undefined
let open: { card: HTMLElement; link: HTMLAnchorElement } | undefined

function getLink(target: EventTarget | null) {
  const link = (target as Element | null)?.closest?.<HTMLAnchorElement>('.prose a[href]')
  return link && !link.closest('figure') ? link : undefined
}

function getTemplate(link: HTMLAnchorElement) {
  const key = getPreviewKey(link.getAttribute('href')!)
  return key
    ? document.querySelector<HTMLTemplateElement>(
        `template[data-link-preview="${CSS.escape(key)}"]`,
      )
    : null
}

/** `y` is the mouse's, to tell which line of a link broken over two it is on. */
function show(link: HTMLAnchorElement, y?: number) {
  clearTimeout(timer)
  const card = getTemplate(link)?.content.firstElementChild?.cloneNode(true)
  if (!(card instanceof HTMLAnchorElement) || !link.isConnected) return

  hide()
  // To the very heading, when the link names one.
  card.href = link.href
  // Pressing on it would take the focus from the link, which closes it before the click lands.
  card.addEventListener('mousedown', (event) => event.preventDefault())
  document.body.append(card)
  const lines = [...link.getClientRects()]
  const line = lines.find(({ top, bottom }) => y !== undefined && y >= top && y <= bottom)
  const { left, top } = placePreview(
    line ?? lines[0] ?? link.getBoundingClientRect(),
    { height: card.offsetHeight, width: card.offsetWidth },
    { height: innerHeight, width: document.documentElement.clientWidth },
  )
  // Placed on the page, whose body holds it, so it scrolls along with its link.
  const body = document.body.getBoundingClientRect()
  card.style.left = `${left - body.left}px`
  card.style.top = `${top - body.top}px`
  open = { card, link }
}

function hide() {
  clearTimeout(timer)
  if (!open) return
  const { card } = open
  open = undefined
  card.dataset['closing'] = ''
  setTimeout(() => card.remove(), FADE)
}

document.addEventListener('pointerover', (event) => {
  if (event.pointerType !== 'mouse' || !desktop.matches) return

  const link = getLink(event.target)
  if (open && (link === open.link || open.card.contains(event.target as Node))) {
    clearTimeout(timer)
    return
  }

  clearTimeout(timer)
  if (link && getTemplate(link)) {
    const { clientY } = event
    timer = setTimeout(() => show(link, clientY), OPEN_DELAY)
  } else if (open) {
    timer = setTimeout(hide, CLOSE_DELAY)
  }
})

// Out of the window altogether, no element is entered.
document.documentElement.addEventListener('pointerleave', () => {
  clearTimeout(timer)
  if (open) timer = setTimeout(hide, CLOSE_DELAY)
})

document.addEventListener('focusin', (event) => {
  const link = getLink(event.target)
  if (link && desktop.matches && link.matches(':focus-visible')) show(link)
})

document.addEventListener('focusout', (event) => {
  if (event.target === open?.link) hide()
})

document.addEventListener('keydown', (event) => {
  if (event.key === 'Escape') hide()
})

document.addEventListener('astro:before-swap', hide)
