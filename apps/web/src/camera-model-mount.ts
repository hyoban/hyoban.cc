// Three.js and the camera's model (src/camera-model-client.ts) load only once the projects page
// is about to show it. When the reader is saving data, or where it can't be drawn, a drawing takes
// its place (`is-still`, src/components/projects/CameraDemo.astro).

let dispose: (() => void) | undefined
let observer: IntersectionObserver | undefined

document.addEventListener('astro:page-load', () => {
  const frame = document.querySelector<HTMLElement>('[data-camera-demo]')
  if (!frame) return
  if ((navigator as { connection?: { saveData?: boolean } }).connection?.saveData) {
    frame.classList.add('is-still')
    return
  }
  observer = new IntersectionObserver(
    ([entry]) => {
      if (!entry!.isIntersecting) return
      observer?.disconnect()
      import('@/camera-model-client')
        .then(({ mountCameraModel }) => {
          // The reader may have gone on to another page meanwhile.
          if (!frame.isConnected) return
          dispose = mountCameraModel(frame)
        })
        .catch((error: unknown) => {
          console.warn('The camera model could not be drawn.', error)
          frame.classList.add('is-still')
        })
    },
    { rootMargin: '50% 0px' },
  )
  observer.observe(frame)
})

document.addEventListener('astro:before-swap', () => {
  observer?.disconnect()
  dispose?.()
  dispose = undefined
})
