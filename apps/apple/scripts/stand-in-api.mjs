// A stand-in API for trying the Apple apps on this Mac: the Worker itself over an in-memory
// database of the made-up records in packages/data-spec/test/fixtures/data, and a few more here,
// with pictures drawn on the spot. Nothing is asked of the real API or image origin.
//
//   vpx apps/apple/scripts/stand-in-api.mjs [port] [clip.mp4]
//
// The clip is what its video and live photo play; without one they have none.
import { readFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { deflateSync, crc32 } from 'node:zlib'

import { handle } from '../../api/src/index.ts'
import { entrySnapshot, setUp, token } from '../../api/test/setup.mjs'

const port = Number(process.argv[2] ?? 8787)
const clip = process.argv[3] && readFileSync(process.argv[3])
const origin = `http://localhost:${port}`

const stamps = { createdAt: '2026-10-01T12:00:00+08:00', updatedAt: '2026-10-01T12:00:00+08:00' }
const uid = (n) => `01M5ZZZZZZZZZZZZZZZZZZZZ${String(n).padStart(2, '0')}`
const image = (entry, n) => ({
  uid: uid(entry * 10 + n),
  alt: `画出来的图 ${n}`,
  type: 'image',
  width: 1600,
  height: 1200,
  published: {
    key: `moments/${uid(entry).toLowerCase()}/${uid(entry * 10 + n).toLowerCase()}.jpg`,
    contentType: 'image/jpeg',
    bytes: 1,
    etag: '0'.repeat(32),
    width: 1600,
    height: 1200,
    variants: [],
  },
})

const video = (entry, n) => ({
  key: `moments/${uid(entry).toLowerCase()}/${uid(entry * 10 + n).toLowerCase()}.mp4`,
  contentType: 'video/mp4',
  bytes: 1,
  etag: '0'.repeat(32),
})

/** What the fixture has none of: several photos, a ride with its number, a private one, a bill at a record's time, long words, a plan. */
const more = [
  {
    uid: uid(1),
    at: '2026-10-21T12:10:00+08:00',
    end: '2026-10-21T13:00:00+08:00',
    place: 'xi-hu',
    reachedBy: 'train',
    parts: {
      text: { v: 1, text: '坐高铁来的，中午先吃饭。' },
      media: { v: 1, items: [1, 2, 3, 4].map((n) => image(1, n)) },
      cost: {
        v: 1,
        kind: 'food',
        items: ['葱油拌面', '小笼包'],
        verdict: 'good',
        amount: 86,
        people: 2,
      },
      transit: {
        v: 1,
        number: 'G7',
        operator: '国铁',
        departs: '2026-10-21T09:00:00+08:00',
        arrives: '2026-10-21T11:00:00+08:00',
        distanceKm: 256,
      },
    },
  },
  {
    uid: uid(2),
    at: '2026-10-21T12:40:00+08:00',
    parts: {
      bill: {
        v: 1,
        visibility: 'public',
        kind: 'expense',
        amount: 86,
        currency: 'CNY',
        category: '餐饮 › 午餐',
        refunded: 6,
      },
    },
  },
  {
    uid: uid(3),
    at: '2026-10-21T18:30:00+08:00',
    visibility: 'private',
    parts: {
      text: { v: 1, text: '只给自己看的。' },
      media: { v: 1, items: [image(3, 1), image(3, 2)] },
    },
  },
  {
    uid: uid(7),
    at: '2026-10-23T23:20:00+08:00',
    end: '2026-10-24T00:40:00+08:00',
    place: 'wai-tan',
    parts: {
      text: { v: 1, text: '待到半夜，零点后付的钱算在这条里。' },
      media: {
        v: 1,
        items: [
          {
            ...image(7, 1),
            type: 'live-photo',
            published: { ...image(7, 1).published, video: video(7, 1) },
          },
          {
            ...image(7, 2),
            type: 'video',
            published: { ...video(7, 2), poster: image(7, 2).published },
          },
        ],
      },
    },
  },
  {
    uid: uid(8),
    at: '2026-10-24T00:10:00+08:00',
    parts: {
      bill: {
        v: 1,
        visibility: 'public',
        kind: 'expense',
        amount: 58,
        currency: 'CNY',
        category: '餐饮 › 夜宵',
      },
    },
  },
  {
    uid: uid(5),
    at: '2026-10-22T08:15:00+08:00',
    place: 'xuan-wu-hu',
    parts: { text: { v: 1, text: '一段写得很长的话，看看超过八行时怎么收尾。'.repeat(12) } },
  },
  {
    uid: uid(6),
    at: '2026-10-22T09:40:00+08:00',
    place: 'xuan-wu-hu',
    parts: { text: { v: 1, text: '两行左右的话，最后一行几乎排满，地点和时间放不下就另起一行。' } },
  },
  {
    uid: uid(4),
    at: '2027-02-10T10:00:00+08:00',
    place: 'wai-tan',
    planned: true,
    parts: { text: { v: 1, text: '计划里的，不该出现在时间线。' } },
  },
].map((entry) => ({ ...entry, ...stamps }))

const { env, importSnapshot } = setUp()
importSnapshot({ ...entrySnapshot, entries: [...entrySnapshot.entries, ...more] })

function chunk(type, data) {
  const body = Buffer.concat([Buffer.from(type), data])
  const length = Buffer.alloc(4)
  const sum = Buffer.alloc(4)
  length.writeUInt32BE(data.length)
  sum.writeUInt32BE(crc32(body))
  return Buffer.concat([length, body, sum])
}

/** A 4:3 gradient in a colour of the key's own. */
function picture(key) {
  const [width, height] = [480, 360]
  const hue = crc32(key) % 360
  const channel = (n) => (at) => {
    const k = (n + hue / 30) % 12
    return Math.round(255 * (0.35 + at * 0.4 - 0.25 * Math.max(-1, Math.min(k - 3, 9 - k, 1))))
  }
  const channels = [0, 8, 4].map(channel)
  const rows = Buffer.alloc((width * 3 + 1) * height)
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      channels.forEach(
        (value, c) =>
          (rows[y * (width * 3 + 1) + 1 + x * 3 + c] = value((x + y) / (width + height))),
      )
    }
  }
  const header = Buffer.alloc(13)
  header.writeUInt32BE(width, 0)
  header.writeUInt32BE(height, 4)
  header.set([8, 2, 0, 0, 0], 8)
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk('IHDR', header),
    chunk('IDAT', deflateSync(rows)),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

createServer(async (request, reply) => {
  if (request.url.endsWith('.mp4')) {
    if (!clip) {
      reply.writeHead(404).end()
      return
    }
    // A player asks for its bytes in ranges.
    const [, from, to] = /bytes=(\d+)-(\d*)/.exec(request.headers.range ?? '') ?? []
    const start = Number(from ?? 0)
    const end = to ? Math.min(Number(to), clip.length - 1) : clip.length - 1
    reply
      .writeHead(from ? 206 : 200, {
        'Content-Type': 'video/mp4',
        'Accept-Ranges': 'bytes',
        'Content-Length': end - start + 1,
        ...(from ? { 'Content-Range': `bytes ${start}-${end}/${clip.length}` } : {}),
      })
      .end(clip.subarray(start, end + 1))
    return
  }
  if (/\/(moments|devices)\//.test(request.url)) {
    reply.writeHead(200, { 'Content-Type': 'image/png' }).end(picture(request.url))
    return
  }
  const response = await handle(
    new Request(origin + request.url, { method: request.method, headers: request.headers }),
    env,
  )
  let body = Buffer.from(await response.arrayBuffer())
  // Its pictures are served here, not from the site's image origin.
  if (request.url === '/' && response.ok)
    body = Buffer.from(JSON.stringify({ ...JSON.parse(body), assets: origin }))
  console.log(request.method, request.url, response.status)
  reply.writeHead(response.status, { 'Content-Type': 'application/json' }).end(body)
}).listen(port, '127.0.0.1', () => console.log(`${origin}, token ${token}`))
