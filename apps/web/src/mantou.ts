// 馒头 on the projects page (components/projects/MantouDemo.astro): his eyes follow the pointer,
// and pressed, he takes in the records round him and gives out the next handful.

export {}

// How long the last record takes to reach him, and he to give out the next.
const TAKE = 560

const wait = (time: number) => new Promise((resolve) => setTimeout(resolve, time))

document.addEventListener('pointermove', ({ clientX, clientY, pointerType }) => {
  const cat =
    pointerType === 'touch' ? null : document.querySelector<HTMLElement>('[data-mantou-cat]')
  if (!cat) return
  const { height, left, top, width } = cat.getBoundingClientRect()
  if (top > innerHeight || top + height < 0) return
  const [x, y] = [clientX - left - width / 2, clientY - top - height / 2]
  // All the way to the side once the pointer is a head away.
  const reach = Math.max(width, Math.hypot(x, y))
  cat.style.setProperty('--look-x', (x / reach).toFixed(3))
  cat.style.setProperty('--look-y', (y / reach).toFixed(3))
})

document.addEventListener('click', async ({ target }) => {
  const stage = (target as Element).closest('[data-mantou-cat]')?.closest('[data-mantou]')
  if (!stage || stage.classList.contains('is-taking')) return
  const handfuls = [...stage.querySelectorAll<HTMLElement>('[data-mantou-records]')]
  const now = handfuls.findIndex((records) => !records.hidden)
  const next = handfuls[(now + 1) % handfuls.length]
  if (now < 0 || !next || handfuls.length < 2) return

  const still = matchMedia('(prefers-reduced-motion: reduce)').matches
  if (!still) {
    stage.classList.add('is-taking')
    handfuls[now]!.classList.add('is-taken')
    next.classList.add('is-taken')
    await wait(TAKE)
  }
  handfuls[now]!.hidden = true
  handfuls[now]!.classList.remove('is-taken')
  next.hidden = false
  // Laid out in his mouth first, to come out of it.
  void next.offsetWidth
  next.classList.remove('is-taken')
  stage.classList.remove('is-taking')
})
