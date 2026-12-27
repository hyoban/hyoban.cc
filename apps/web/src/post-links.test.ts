import { expect, test } from 'vite-plus/test'

import { formatDayRange } from './moments/record-date.ts'
import {
  getMomentId,
  getPreviewKey,
  getPreviewKeys,
  getPreviewSwitch,
  getTripId,
  placePreview,
} from './post-links.ts'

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

test("a trip's playback previews the trip, and the site's reviews, maps and use page themselves", () => {
  expect(getPreviewKey('/trip/2026-yunnan/play/')).toBe('trip/2026-yunnan')
  expect(getPreviewKey('/trip/2026/yunnan/play/a1/')).toBe('trip/2026-yunnan')
  expect(getPreviewKey('/2025/')).toBe('page/2025')
  expect(getPreviewKey('https://hyoban.cc/map/')).toBe('page/map')
  expect(getPreviewKey('/map/2026/')).toBe('page/map/2026')
  expect(getPreviewKey('/map/2026/06/')).toBe('page/map/2026/06')
  expect(getPreviewKey('/use/#software')).toBe('page/use')
  expect(getPreviewKey('/here.md')).toBeUndefined()
})

test('a Bilibili video, user or post has a preview, whatever follows its id, and its other pages none', () => {
  expect(getPreviewKey('https://www.bilibili.com/video/BV1xx411c7mD/?p=2')).toBe(
    'bilibili/video/BV1xx411c7mD',
  )
  expect(getPreviewKey('https://m.bilibili.com/video/av170001')).toBe('bilibili/video/av170001')
  expect(getPreviewKey('https://space.bilibili.com/12345?from=search')).toBe('bilibili/space/12345')
  expect(getPreviewKey('https://www.bilibili.com/opus/67890#reply')).toBe('bilibili/opus/67890')
  expect(getPreviewKey('https://space.bilibili.com/12345/video')).toBeUndefined()
  expect(getPreviewKey('https://www.bilibili.com/bangumi/play/ss12345')).toBeUndefined()
  expect(getPreviewKey('https://example.com/video/BV1xx411c7mD')).toBeUndefined()
})

test('a GitHub user, repository, issue or pull request has a preview, and a file none', () => {
  expect(getPreviewKey('https://github.com/someone?tab=repositories')).toBe('github/someone')
  expect(getPreviewKey('https://github.com/someone/some.repo/')).toBe('github/someone/some.repo')
  expect(getPreviewKey('https://github.com/someone/repo/tree/main/src#readme')).toBe(
    'github/someone/repo',
  )
  expect(getPreviewKey('https://github.com/someone/repo/issues/12#issuecomment-3')).toBe(
    'github/someone/repo/12',
  )
  expect(getPreviewKey('https://github.com/someone/repo/pull/34')).toBe('github/someone/repo/34')
  expect(getPreviewKey('https://github.com/someone/repo/blob/main/a.ts#L1')).toBeUndefined()
  expect(getPreviewKey('https://github.com')).toBeUndefined()
})

test('a YouTube video has a preview by either of its addresses', () => {
  expect(getPreviewKey('https://youtu.be/abcdefghi-_?si=x')).toBe('youtube/abcdefghi-_')
  expect(getPreviewKey('https://www.youtube.com/watch?list=a&amp;v=abcdefghi-_&t=1')).toBe(
    'youtube/abcdefghi-_',
  )
  expect(getPreviewKey('https://www.youtube.com/@someone')).toBeUndefined()
})

test("a trip's days name the year once, unless it ends in another", () => {
  expect(formatDayRange('2026-04-04', '2026-04-05')).toBe('2026 年 4 月 4 日 – 4 月 5 日')
  expect(formatDayRange('2026-12-31', '2027-01-03')).toBe('2026 年 12 月 31 日 – 2027 年 1 月 3 日')
  expect(formatDayRange('2026-04-04', '2026-04-04')).toBe('2026 年 4 月 4 日')
})

test('a preview goes below its link, above when only there it fits, within the sides', () => {
  const card = { height: 300, width: 280 }
  const viewport = { height: 800, width: 1000 }

  expect(placePreview({ bottom: 120, left: 200, right: 260, top: 100 }, card, viewport)).toEqual({
    anchorY: 126,
    left: 200,
    originX: 30,
    side: 'bottom',
    top: 126,
  })
  // Clamped to the right edge, transform-origin tracks the link's center inside the card.
  expect(placePreview({ bottom: 720, left: 900, right: 960, top: 700 }, card, viewport)).toEqual({
    anchorY: 694,
    left: 704,
    originX: 226,
    side: 'top',
    top: 394,
  })
  // In a window too short for either, below, where the page can scroll to it.
  expect(
    placePreview({ bottom: 220, left: 0, right: 20, top: 200 }, card, { height: 400, width: 1000 }),
  ).toEqual({
    anchorY: 226,
    left: 16,
    originX: 16,
    side: 'bottom',
    top: 226,
  })
})

test('switching previews morphs nearby same-side links with direction, and reopens on flips or jumps', () => {
  const base = { bottom: 220, left: 100, right: 160, top: 200 }

  expect(
    getPreviewSwitch(base, { bottom: 220, left: 200, right: 260, top: 200 }, 'bottom', 'bottom'),
  ).toEqual({ direction: 'right', morph: true })
  expect(
    getPreviewSwitch(base, { bottom: 220, left: 20, right: 80, top: 200 }, 'bottom', 'bottom'),
  ).toEqual({ direction: 'left', morph: true })
  expect(
    getPreviewSwitch(base, { bottom: 280, left: 100, right: 160, top: 260 }, 'bottom', 'bottom'),
  ).toEqual({ direction: 'down', morph: true })
  expect(
    getPreviewSwitch(base, { bottom: 160, left: 100, right: 160, top: 140 }, 'bottom', 'bottom'),
  ).toEqual({ direction: 'up', morph: true })
  // Tiny movement within tolerance still morphs without a directional slide.
  expect(
    getPreviewSwitch(base, { bottom: 222, left: 102, right: 162, top: 202 }, 'bottom', 'bottom'),
  ).toEqual({ direction: undefined, morph: true })
  // Flipping sides or jumping across distant paragraphs reopens in place.
  expect(
    getPreviewSwitch(base, { bottom: 220, left: 200, right: 260, top: 200 }, 'bottom', 'top'),
  ).toEqual({ direction: undefined, morph: false })
  expect(
    getPreviewSwitch(base, { bottom: 820, left: 100, right: 160, top: 800 }, 'bottom', 'bottom'),
  ).toEqual({ direction: undefined, morph: false })
})
