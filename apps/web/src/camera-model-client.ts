import { buildA7C2Model, createTechnicalDrawing } from '@hyoban/a7c2-model'
import {
  Color,
  DirectionalLight,
  HemisphereLight,
  Mesh,
  type Object3D,
  PerspectiveCamera,
  Raycaster,
  Scene,
  Texture,
  Vector2,
  WebGLRenderer,
} from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'

// The α7C II of a7c2.hyoban.cc on the projects page, in the package's line art. Dragging turns
// it, up and down with a mouse only, as a finger's vertical drag scrolls the page; a tap on one of
// its buttons presses it. It draws only while something moves and it's in sight.

/** What the paper is so that it comes out as the tile's own ground, `--color-inline`: as it is by
 * light, and by dark as the drawing's shader inverts it. */
const PAPER = { light: new Color(0xf9f9f8), dark: new Color(0xfefef9) }
/** How far from straight above the view may tilt, so that it never goes under the camera. */
const TILT = { from: Math.PI / 6, to: Math.PI / 1.9 }
/** How far a press may wander and still be a tap, in pixels. */
const TAP_SLOP = 6

export function mountCameraModel(frame: HTMLElement) {
  const renderer = new WebGLRenderer({ antialias: true })
  renderer.setPixelRatio(Math.min(devicePixelRatio, 2))
  const canvas = renderer.domElement
  canvas.setAttribute('role', 'img')
  canvas.setAttribute('aria-label', '索尼 α7C II 的 3D 线稿模型，拖动可以转动')

  // Its screen is off.
  const screen = document.createElement('canvas')
  screen.width = 960
  screen.height = 640
  screen.getContext('2d')!.fillRect(0, 0, screen.width, screen.height)

  const model = buildA7C2Model(screen)
  model.setRenderStyle('lineart')
  model.setLens('fe40g')

  const scene = new Scene()
  const light = new DirectionalLight(0xffffff, 1.75)
  light.position.set(-12, 18, 20)
  scene.add(model.root, light, new HemisphereLight(0xffffff, 0xe5edff, 1.1))

  const camera = new PerspectiveCamera(26, 2, 0.2, 140)
  camera.position.set(-13, 7, 25)
  const drawing = createTechnicalDrawing(renderer, camera)

  const controls = new OrbitControls(camera, canvas)
  // A little below its middle, where it sits centred with its lens towards the reader.
  controls.target.set(0, -0.6, 0)
  controls.enableZoom = false
  controls.enablePan = false
  controls.minPolarAngle = TILT.from
  controls.maxPolarAngle = TILT.to
  controls.enableDamping = !matchMedia('(prefers-reduced-motion: reduce)').matches
  canvas.style.touchAction = 'pan-y'

  const dark = matchMedia('(prefers-color-scheme: dark)')
  let request = 0
  let inSight = true

  function render() {
    scene.background = dark.matches ? PAPER.dark : PAPER.light
    drawing.render(scene, dark.matches)
  }

  function draw(now: number) {
    request = 0
    const turning = controls.update()
    const moving = model.tickAnimations(now)
    render()
    if (turning || moving) invalidate()
  }

  function invalidate() {
    if (inSight) request ||= requestAnimationFrame(draw)
  }

  const resize = new ResizeObserver(() => {
    const { clientHeight, clientWidth } = frame
    if (!clientHeight || !clientWidth) return
    renderer.setSize(clientWidth, clientHeight)
    camera.aspect = clientWidth / clientHeight
    camera.updateProjectionMatrix()
    // At once: a resized canvas is blank until it's drawn.
    render()
    frame.classList.add('is-drawn')
    invalidate()
  })
  const sight = new IntersectionObserver(([entry]) => {
    inSight = entry!.isIntersecting
    invalidate()
  })

  const raycaster = new Raycaster()
  let pressed: { x: number; y: number } | undefined

  canvas.addEventListener('pointerdown', ({ clientX: x, clientY: y }) => (pressed = { x, y }))
  canvas.addEventListener('pointerup', ({ clientX, clientY }) => {
    if (!pressed || Math.hypot(clientX - pressed.x, clientY - pressed.y) > TAP_SLOP) return
    const box = canvas.getBoundingClientRect()
    raycaster.setFromCamera(
      new Vector2(
        ((clientX - box.left) / box.width) * 2 - 1,
        1 - ((clientY - box.top) / box.height) * 2,
      ),
      camera,
    )
    // Whatever solid part is nearest, so that no button is pressed through the body.
    const solid: Mesh[] = []
    model.root.traverseVisible((object) => {
      if (
        object instanceof Mesh &&
        ![object.material].flat().some(({ transparent }) => transparent)
      )
        solid.push(object)
    })
    const [hit] = raycaster.intersectObjects(solid, false)
    for (let part: Object3D | null = hit?.object ?? null; part; part = part.parent) {
      const button = model.clickableButtons.find(({ mesh }) => mesh === part)
      if (button) model.triggerButtonPress(button.mesh)
    }
    invalidate()
  })

  controls.addEventListener('change', invalidate)
  dark.addEventListener('change', invalidate)
  resize.observe(frame)
  sight.observe(frame)
  frame.append(canvas)

  return () => {
    cancelAnimationFrame(request)
    inSight = false
    resize.disconnect()
    sight.disconnect()
    dark.removeEventListener('change', invalidate)
    controls.dispose()
    drawing.dispose()
    model.root.traverse((object) => {
      if (!(object instanceof Mesh)) return
      object.geometry.dispose()
      for (const material of [object.material].flat()) {
        for (const value of Object.values(material)) if (value instanceof Texture) value.dispose()
        material.dispose()
      }
    })
    renderer.dispose()
    canvas.remove()
    frame.classList.remove('is-drawn')
  }
}
