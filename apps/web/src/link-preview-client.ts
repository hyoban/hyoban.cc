import { getPreviewKey, getPreviewSwitch, placePreview, type PreviewSide } from './post-links.ts'

// Shows the preview of a sentence's link to a Moment, trip, post or page on another site
// (LinkPreviews.astro) while a mouse rests on it or the keyboard focuses it, where there is a mouse: a touch follows the
// link as ever. One shared card shell glides between nearby links with zero open delay and a
// direction-aware viewport swap, and stays interruptible mid-transition. It listens on the
// document once, so it carries over across Astro page swaps.

const OPEN_DELAY = 150
// Long enough to cross onto the card or over spaces between adjacent links.
const CLOSE_DELAY = 180

const desktop = matchMedia('(hover: hover) and (pointer: fine)')
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)')

type LineRect = { bottom: number; left: number; right: number; top: number }
type Shell = {
  popup: HTMLElement
  positioner: HTMLElement
  viewport: HTMLElement
}
type OpenState = {
  closing: boolean
  /** Trigger line rect in body coordinates so direction/distance stays accurate after scrolling. */
  docRect: LineRect
  instant: boolean
  link: HTMLAnchorElement
  shell: Shell
  side: PreviewSide
}

let timer: ReturnType<typeof setTimeout> | undefined
let open: OpenState | undefined
let closeRun = 0
let swapRun = 0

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

function getShell(): Shell | undefined {
  const positioner = document.querySelector<HTMLElement>('[data-link-preview-positioner]')
  const popup = positioner?.querySelector<HTMLElement>('[data-link-preview-popup]')
  const viewport = positioner?.querySelector<HTMLElement>('[data-link-preview-viewport]')
  if (!positioner || !popup || !viewport) return undefined
  // Pressing on the card would blur the trigger link and close it before the click lands.
  if (!popup.dataset['bound']) {
    popup.dataset['bound'] = '1'
    popup.addEventListener('mousedown', (event) => event.preventDefault())
  }
  return { popup, positioner, viewport }
}

function getLineRect(link: HTMLAnchorElement, y?: number): LineRect {
  const lines = [...link.getClientRects()]
  const line =
    lines.find(({ top, bottom }) => y !== undefined && y >= top && y <= bottom) ??
    lines[0] ??
    link.getBoundingClientRect()
  return { bottom: line.bottom, left: line.left, right: line.right, top: line.top }
}

function setPosition(shell: Shell, placement: ReturnType<typeof placePreview>, body: DOMRect) {
  const x = Math.round(placement.left - body.left)
  const y = Math.round(placement.anchorY - body.top)
  shell.positioner.dataset['side'] = placement.side
  shell.positioner.style.transform = `translate3d(${x}px, ${y}px, 0)`
  shell.popup.style.transformOrigin = `${placement.originX}px ${placement.side === 'bottom' ? '0%' : '100%'}`
}

function waitAnimations(elements: Element[], onDone: () => void) {
  const animations = elements.flatMap((el) =>
    typeof el.getAnimations === 'function' ? el.getAnimations() : [],
  )
  if (animations.length === 0) {
    onDone()
    return
  }
  void Promise.allSettled(animations.map((animation) => animation.finished)).then(onDone)
}

function clearPrevious(viewport: HTMLElement) {
  for (const node of viewport.querySelectorAll('[data-previous]')) node.remove()
}

function setActiveLink(next?: HTMLAnchorElement) {
  if (open && open.link !== next) delete open.link.dataset['previewOpen']
  if (next) next.dataset['previewOpen'] = ''
}

function revive() {
  if (!open?.closing) return
  closeRun++
  open.closing = false
  open.link.dataset['previewOpen'] = ''
  delete open.shell.popup.dataset['closing']
}

function show(link: HTMLAnchorElement, options: { instant?: boolean; y?: number } = {}) {
  clearTimeout(timer)
  const shell = getShell()
  const content = getTemplate(link)?.content.firstElementChild?.cloneNode(true)
  if (!shell || !(content instanceof HTMLElement) || !link.isConnected) return

  // To the very heading, when the link names one. A card with a link of its own besides marks
  // which part is the link's.
  const target = content.querySelector('[data-link-preview-target]') ?? content
  if (target instanceof HTMLAnchorElement) target.href = link.href

  const instant = Boolean(options.instant)
  const lineRect = getLineRect(link, options.y)
  const wasOpen = open && open.shell.positioner === shell.positioner
  const prevState = wasOpen ? open : undefined

  closeRun++
  swapRun++
  const currentSwap = swapRun
  const { popup, positioner, viewport } = shell

  // Cancel any closing state cleanly before measuring or morphing.
  delete popup.dataset['closing']
  setActiveLink(link)

  const body = document.body.getBoundingClientRect()
  const docRect: LineRect = {
    bottom: lineRect.bottom - body.top,
    left: lineRect.left - body.left,
    right: lineRect.right - body.left,
    top: lineRect.top - body.top,
  }
  const viewportSize = { height: innerHeight, width: document.documentElement.clientWidth }

  // Case 1: Fresh open from closed (or detached shell after navigation).
  if (!prevState) {
    clearPrevious(viewport)
    viewport.style.height = ''
    viewport.style.transition = ''
    delete viewport.dataset['direction']

    content.dataset['current'] = ''
    viewport.replaceChildren(content)

    positioner.dataset['instant'] = ''
    if (!instant) popup.dataset['startingStyle'] = ''
    else delete popup.dataset['startingStyle']

    positioner.hidden = false
    const placement = placePreview(
      lineRect,
      { height: popup.offsetHeight, width: popup.offsetWidth },
      viewportSize,
    )
    setPosition(shell, placement, body)

    if (!instant) {
      // Commit starting styles before releasing the entry transition on the same frame.
      void popup.offsetHeight
      delete positioner.dataset['instant']
      delete popup.dataset['startingStyle']
    }

    open = { closing: false, docRect, instant, link, shell, side: placement.side }
    return
  }

  // Case 2: Switching while already open (or mid-close).
  clearPrevious(viewport)
  const prevNode = viewport.querySelector<HTMLElement>('[data-current]')
  // Computed height tracks an in-flight height transition without parent scale distortion.
  const prevHeight = parseFloat(getComputedStyle(viewport).height) || viewport.offsetHeight

  // Park previous content out of layout flow so the new content defines the natural height.
  if (prevNode) {
    delete prevNode.dataset['current']
    delete prevNode.dataset['startingStyle']
    prevNode.dataset['previous'] = ''
    prevNode.inert = true
  }

  content.dataset['current'] = ''
  viewport.style.transition = 'none'
  viewport.style.height = 'auto'
  viewport.append(content)

  const nextHeight = content.offsetHeight
  const borderY = popup.offsetHeight - nextHeight
  const placement = placePreview(
    lineRect,
    { height: nextHeight + borderY, width: popup.offsetWidth },
    viewportSize,
  )
  const sw = getPreviewSwitch(prevState.docRect, docRect, prevState.side, placement.side)
  const canMorph = sw.morph && !instant && !reducedMotion.matches && Boolean(prevNode)

  if (canMorph && prevNode) {
    delete positioner.dataset['instant']
    delete popup.dataset['startingStyle']

    if (sw.direction) viewport.dataset['direction'] = sw.direction
    else delete viewport.dataset['direction']

    content.dataset['startingStyle'] = ''
    viewport.style.height = `${prevHeight}px`

    // Commit old height + incoming offset, then run position, height, and content together.
    void viewport.offsetHeight

    viewport.style.transition = ''
    viewport.style.height = `${nextHeight}px`
    delete content.dataset['startingStyle']
    prevNode.dataset['endingStyle'] = ''
    setPosition(shell, placement, body)

    waitAnimations([viewport, content, prevNode], () => {
      if (swapRun !== currentSwap) return
      prevNode.remove()
      viewport.style.height = ''
      delete viewport.dataset['direction']
    })
  } else {
    // Far jump, side flip, keyboard focus, or reduced motion: reposition without flying across.
    prevNode?.remove()
    viewport.style.height = ''
    viewport.style.transition = ''
    delete viewport.dataset['direction']

    positioner.dataset['instant'] = ''
    if (!instant) popup.dataset['startingStyle'] = ''
    else delete popup.dataset['startingStyle']

    setPosition(shell, placement, body)

    if (!instant) {
      void popup.offsetHeight
      delete positioner.dataset['instant']
      delete popup.dataset['startingStyle']
    }
  }

  open = { closing: false, docRect, instant, link, shell, side: placement.side }
}

function hide(immediate = false) {
  clearTimeout(timer)
  if (!open) return

  const state = open
  const { popup, positioner, viewport } = state.shell
  closeRun++
  const currentClose = closeRun

  if (immediate || state.instant) {
    swapRun++
    setActiveLink(undefined)
    open = undefined
    delete popup.dataset['closing']
    delete popup.dataset['startingStyle']
    delete positioner.dataset['instant']
    clearPrevious(viewport)
    viewport.style.height = ''
    viewport.style.transition = ''
    delete viewport.dataset['direction']
    viewport.replaceChildren()
    positioner.hidden = true
    return
  }

  if (state.closing) return
  state.closing = true
  delete state.link.dataset['previewOpen']
  popup.dataset['closing'] = ''

  waitAnimations([popup], () => {
    if (closeRun !== currentClose) return
    swapRun++
    open = undefined
    delete popup.dataset['closing']
    clearPrevious(viewport)
    viewport.style.height = ''
    viewport.style.transition = ''
    delete viewport.dataset['direction']
    viewport.replaceChildren()
    positioner.hidden = true
  })
}

document.addEventListener('pointerover', (event) => {
  if (event.pointerType !== 'mouse' || !desktop.matches) return

  const link = getLink(event.target)
  if (open && (link === open.link || open.shell.positioner.contains(event.target as Node))) {
    clearTimeout(timer)
    revive()
    return
  }

  clearTimeout(timer)
  if (link && getTemplate(link)) {
    const { clientY } = event
    if (open) {
      // Already exploring previews: switch right away with no open delay.
      show(link, { y: clientY })
    } else {
      timer = setTimeout(() => show(link, { y: clientY }), OPEN_DELAY)
    }
  } else if (open) {
    timer = setTimeout(() => hide(false), CLOSE_DELAY)
  }
})

// Out of the window altogether, no element is entered.
document.documentElement.addEventListener('pointerleave', () => {
  clearTimeout(timer)
  if (open) timer = setTimeout(() => hide(false), CLOSE_DELAY)
})

document.addEventListener('focusin', (event) => {
  const link = getLink(event.target)
  if (link && desktop.matches && link.matches(':focus-visible') && getTemplate(link)) {
    show(link, { instant: true })
  } else if (open?.instant) {
    hide(true)
  }
})

document.addEventListener('focusout', (event) => {
  if (event.target === open?.link) hide(open.instant)
})

document.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && open) hide(true)
})

window.addEventListener('resize', () => {
  if (open) hide(true)
})

document.addEventListener('astro:before-swap', () => hide(true))
