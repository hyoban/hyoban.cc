import { expect, test } from 'vite-plus/test'

import { formatDayRange } from './moments/record-date.ts'
import { getMomentId, getPreviewKeys, getTripId, placePreview } from './post-links.ts'

test("a Moment's address gives its id, with the site's own in front or without", () => {
  expect(getMomentId('/m/01JT5BEW80/')).toBe('01jt5bew80')
  expect(getMomentId('https://hyoban.cc/m/01jt5bew80')).toBe('01jt5bew80')
  expect(getMomentId('https://example.com/m/01jt5bew80/')).toBeUndefined()
  expect(getMomentId('/trip/2026/yunnan/')).toBeUndefined()
})

test("a trip's address gives its id, by its year or whole, and its playback none", () => {
  expect(getTripId('/trip/2026/yunnan/')).toBe('2026-yunnan')
  expect(getTripId('/trip/2026-yunnan/')).toBe('2026-yunnan')
  expect(getTripId('https://hyoban.cc/trip/2026/yunnan')).toBe('2026-yunnan')
  expect(getTripId('/trip/2026-yunnan/play/')).toBeUndefined()
  expect(getTripId('/trip/2026/yunnan/play/')).toBeUndefined()
})

test("a post's previews are of the links in its sentences, each once, not of its cards", () => {
  const html = [
    '<p><a href="/m/a1/">一</a>、<a title="二" href="/m/b2/">二</a>、<a href="/m/a1/">又一</a></p>',
    '<figure class="moment-embed"><figcaption><a href="/m/c3/">卡片</a></figcaption></figure>',
    '<figure class="trip-covers"><figcaption><a href="/trip/2025/chuanxi/">封面</a></figcaption></figure>',
    '<p><a href="/trip/2026/yunnan/">旅程</a><a href="/here/">文章</a><a href="/here/#开始">小节</a></p>',
    '<p><a href="#fn">脚注</a><a href="https://example.com/here/">别处</a></p>',
  ].join('')

  expect(getPreviewKeys(html)).toEqual(['m/a1', 'm/b2', 'trip/2026-yunnan', 'post/here'])
})

test("a trip's days name the year once, unless it ends in another", () => {
  expect(formatDayRange('2026-04-04', '2026-04-05')).toBe('2026 年 4 月 4 日 – 4 月 5 日')
  expect(formatDayRange('2026-12-31', '2027-01-03')).toBe('2026 年 12 月 31 日 – 2027 年 1 月 3 日')
  expect(formatDayRange('2026-04-04', '2026-04-04')).toBe('2026 年 4 月 4 日')
})

test('a preview goes below its link, above when only there it fits, within the sides', () => {
  const card = { height: 300, width: 280 }
  const viewport = { height: 800, width: 1000 }

  expect(placePreview({ bottom: 120, left: 200, top: 100 }, card, viewport)).toEqual({
    left: 200,
    top: 126,
  })
  expect(placePreview({ bottom: 720, left: 900, top: 700 }, card, viewport)).toEqual({
    left: 704,
    top: 394,
  })
  // In a window too short for either, below, where the page can scroll to it.
  expect(
    placePreview({ bottom: 220, left: 0, top: 200 }, card, { height: 400, width: 1000 }),
  ).toEqual({ left: 16, top: 226 })
})
