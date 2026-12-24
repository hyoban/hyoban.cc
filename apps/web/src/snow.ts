// The snow at the top of the single-column pages in winter (src/components/Snow.astro).

interface Flake {
  x: number
  y: number
  /** Across, in pixels. */
  size: number
  /** Pixels a second. */
  speed: number
  opacity: number
  /** Where in its sway it is, in radians. */
  phase: number
  /** Which way up it is, in radians, and how much it turns a second. */
  angle: number
  spin: number
  /** Close by and out of focus. */
  blurred: boolean
}

/** December to February, by the reader's own clock. */
export function isSnowSeason(date: Date): boolean {
  const month = date.getMonth()
  return month === 11 || month <= 1
}

const AREA_PER_FLAKE = 4000
const MAX_FLAKES = 120
/** How far past the edges a flake goes before it comes back on the other side. */
const MARGIN = 16

function createFlake(width: number, height: number): Flake {
  // The nearer a flake, the larger, faster and clearer it is; a few are so near they blur.
  const depth = Math.random()
  const blurred = Math.random() < 0.08
  return {
    x: Math.random() * width,
    y: Math.random() * height,
    size: blurred ? 16 + depth * 8 : 5 + depth * 6,
    speed: blurred ? 44 + depth * 16 : 16 + depth * 28,
    opacity: blurred ? 0.5 : 0.35 + depth * 0.65,
    phase: Math.random() * Math.PI * 2,
    angle: Math.random() * Math.PI * 2,
    spin: Math.random() - 0.5,
    blurred,
  }
}

const SPRITE_SIZE = 96

/** A six-armed flake, drawn once and then stamped at every size. */
function drawSprite(color: string, blurred: boolean): HTMLCanvasElement {
  const sprite = document.createElement('canvas')
  sprite.width = SPRITE_SIZE
  sprite.height = SPRITE_SIZE
  const context = sprite.getContext('2d')!
  const center = SPRITE_SIZE / 2
  const arm = SPRITE_SIZE * (blurred ? 0.34 : 0.44)
  context.strokeStyle = color
  context.lineWidth = SPRITE_SIZE * 0.09
  context.lineCap = 'round'
  context.translate(center, center)
  if (blurred) {
    // Only its shadow is seen, the flake itself being off the canvas: Safari has no
    // canvas filter to blur it with.
    context.shadowColor = color
    context.shadowBlur = SPRITE_SIZE * 0.14
    context.shadowOffsetX = SPRITE_SIZE * 2
    context.translate(-SPRITE_SIZE * 2, 0)
  }
  context.beginPath()
  for (let i = 0; i < 6; i++) {
    context.moveTo(0, 0)
    context.lineTo(0, -arm)
    // The two twigs near its end.
    context.moveTo(-arm * 0.28, -arm * 0.88)
    context.lineTo(0, -arm * 0.58)
    context.lineTo(arm * 0.28, -arm * 0.88)
    context.rotate(Math.PI / 3)
  }
  context.stroke()
  return sprite
}

/** Snows on the canvas, in its CSS color, until the returned function is called. */
export function startSnow(canvas: HTMLCanvasElement): () => void {
  const context = canvas.getContext('2d')
  if (!context) return () => {}

  let width = 0
  let height = 0
  let ratio = 1
  let flakes: Flake[] = []
  let sharp: HTMLCanvasElement
  let blurred: HTMLCanvasElement
  let frame = 0
  let visible = true
  let last = performance.now()

  const draw = (now: number) => {
    // A tab come back to goes on from where it was.
    const elapsed = Math.min(Math.max(now - last, 0), 100) / 1000
    last = now
    context.setTransform(1, 0, 0, 1, 0, 0)
    context.clearRect(0, 0, canvas.width, canvas.height)
    for (const flake of flakes) {
      flake.phase += elapsed * 0.6
      flake.angle += flake.spin * elapsed
      flake.x += Math.sin(flake.phase) * flake.speed * 0.3 * elapsed
      flake.y += flake.speed * elapsed
      if (flake.y > height + MARGIN) {
        flake.y = -MARGIN
        flake.x = Math.random() * width
      }
      if (flake.x > width + MARGIN) flake.x = -MARGIN
      else if (flake.x < -MARGIN) flake.x = width + MARGIN
      context.globalAlpha = flake.opacity
      const cos = Math.cos(flake.angle) * ratio
      const sin = Math.sin(flake.angle) * ratio
      context.setTransform(cos, sin, -sin, cos, flake.x * ratio, flake.y * ratio)
      const sprite = flake.blurred ? blurred : sharp
      context.drawImage(sprite, -flake.size / 2, -flake.size / 2, flake.size, flake.size)
    }
    if (visible) frame = requestAnimationFrame(draw)
  }

  const updateColor = () => {
    const { color } = getComputedStyle(canvas)
    sharp = drawSprite(color, false)
    blurred = drawSprite(color, true)
  }

  const resize = () => {
    const nextWidth = canvas.clientWidth
    const nextHeight = canvas.clientHeight
    // The flakes there are spread over the new size.
    for (const flake of flakes) {
      flake.x *= nextWidth / width
      flake.y *= nextHeight / height
    }
    width = nextWidth
    height = nextHeight
    const count = Math.min(MAX_FLAKES, Math.round((width * height) / AREA_PER_FLAKE))
    flakes = Array.from({ length: count }, (_, i) => flakes[i] ?? createFlake(width, height))
    ratio = Math.min(devicePixelRatio, 2)
    canvas.width = Math.round(width * ratio)
    canvas.height = Math.round(height * ratio)
    // Drawn again at once, so that it doesn't blink while the window is dragged.
    cancelAnimationFrame(frame)
    draw(performance.now())
  }

  updateColor()
  const observer = new ResizeObserver(() => {
    if (canvas.clientWidth && canvas.clientHeight) resize()
  })
  observer.observe(canvas)
  // Still while it's scrolled out of sight.
  const sight = new IntersectionObserver((entries) => {
    visible = entries.at(-1)!.isIntersecting
    cancelAnimationFrame(frame)
    if (visible) draw(performance.now())
  })
  sight.observe(canvas)
  const dark = matchMedia('(prefers-color-scheme: dark)')
  dark.addEventListener('change', updateColor)

  return () => {
    cancelAnimationFrame(frame)
    observer.disconnect()
    sight.disconnect()
    dark.removeEventListener('change', updateColor)
    context.setTransform(1, 0, 0, 1, 0, 0)
    context.clearRect(0, 0, canvas.width, canvas.height)
  }
}
