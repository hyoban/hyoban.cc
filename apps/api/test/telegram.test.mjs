import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'vite-plus/test'

import { syncChannel, TelegramError } from '../src/telegram.ts'
import { call, publishMoments, setUp, snapshot, token } from './setup.mjs'

// The Telegram channel, brought up to date with the Moments as they publish, change and
// go, against a bot that keeps the calls it is sent.

const dockMoment = JSON.parse(readFileSync(new URL('fixtures/dock-moment.json', import.meta.url)))
const photo = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 4])
const owner = { auth: token }
const nanjing = snapshot.places.nanjing.name
/** The fixture's trip the dock's Moment falls in. */
const trip = snapshot.trips.find((record) => record.id === '2026-national-day-road-trip').title
/** When the dock's Moment was, as its post says it: the year only once it is another year. */
const at = `🕐 ${new Date().getUTCFullYear() === 2026 ? '' : '2026年'}10月1日 17:40`

/** The repository's data/, with the channel synced up to it as the migration leaves it on deploy. */
function setUpChannel() {
  const setup = setUp()

  setup.importSnapshot()
  setup.sqlite.exec(`
    UPDATE meta SET value = '2026-01-01T00:00:00Z' WHERE key = 'telegram_since';
    UPDATE meta SET value = (SELECT value FROM meta WHERE key = 'revision') WHERE key = 'telegram_revision';
  `)

  const calls = []
  /** The photos fetched from the image origin to upload. */
  const fetched = []
  /** How the image origin answers. */
  const origin = { status: 200 }
  let nextMessage = 100
  const telegram = {
    failing: false,
    async call(method, body) {
      if (telegram.failing) {
        throw new TelegramError(500, 'Internal Server Error')
      }

      const params = body instanceof FormData ? Object.fromEntries(body) : body

      calls.push({ method, params })

      if (method === 'sendMediaGroup') {
        return JSON.parse(params.media).map(() => ({ message_id: nextMessage++ }))
      }

      return method.startsWith('send') ? { message_id: nextMessage++ } : true
    },
  }
  const sync = () =>
    syncChannel({
      db: setup.env.DB,
      bucket: setup.bucket,
      telegram,
      chat: '@channel',
      async fetchPhoto(url) {
        fetched.push(url)
        return new Response(photo, {
          status: origin.status,
          headers: { 'Content-Type': 'image/jpeg' },
        })
      },
      now: new Date().toISOString().replace(/\.\d{3}Z$/, 'Z'),
    })

  return { ...setup, calls, fetched, origin, telegram, sync }
}

async function publish(env, changes = {}) {
  const moment = { ...dockMoment, places: ['nanjing'], ...changes }

  await call(env, 'PUT', `/v2/entries/${moment.uid}/media/${moment.media[0]?.uid}/image`, {
    ...owner,
    body: photo,
    headers: { 'Content-Type': 'image/jpeg' },
  })

  const { status } = await publishMoments(env, { moments: [moment] })

  assert.equal(status, 200)
}

test('a Moment published is posted once, its words under its photo with the place and trip and no link', async () => {
  const { env, calls, fetched, sync } = setUpChannel()

  assert.deepEqual(
    await sync(),
    { posted: 0, edited: 0, deleted: 0 },
    'the Moments before stay off',
  )

  await publish(env)

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })
  assert.equal(calls.length, 1)
  assert.equal(calls[0].method, 'sendPhoto')
  assert.equal(calls[0].params.chat_id, '@channel')
  assert.equal(calls[0].params.caption, `在码头等船。\n\n📍 ${nanjing} ${at} 🧳 ${trip}`)
  assert.deepEqual(fetched, [
    'https://image.hyoban.cc/cdn-cgi/image/width=2560,format=jpeg/moments/01m3vdbhc042d43kwzwe67yp1t/01m3vdbhc1hw3w1z58armsh236.jpg',
  ])
  assert.ok(calls[0].params.photo instanceof File, 'uploaded, not left for Telegram to fetch')
  assert.deepEqual(new Uint8Array(await calls[0].params.photo.arrayBuffer()), photo)
  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 0 }, 'and not again')
})

test('a private trip is left out of the post', async () => {
  const { env, calls, sqlite, sync } = setUpChannel()

  sqlite.exec(`UPDATE collections SET record = json_set(record, '$.visibility', 'private')`)
  await sync()
  await publish(env)

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })
  assert.equal(calls[0].params.caption, `在码头等船。\n\n📍 ${nanjing} ${at}`)
})

test("a meal's post adds each one's share and its verdict to the place", async () => {
  const { env, calls, sync } = setUpChannel()

  await sync()
  await publish(env, {
    food: { dishes: ['盐水鸭'], verdict: 'good', bill: { amount: 177.4, people: 5 } },
  })

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })
  assert.equal(
    calls[0].params.caption,
    `在码头等船。\n\n📍 ${nanjing} ${at} 🧳 ${trip} 💰 人均 ¥35.48 😋 好吃`,
  )
})

test("a cost's post adds each one's share and whether it was worth it", async () => {
  const { env, calls, sync } = setUpChannel()

  await sync()
  await publish(env, { cost: { items: ['门票'], verdict: 'bad', amount: 120, people: 2 } })

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })
  assert.equal(
    calls[0].params.caption,
    `在码头等船。\n\n📍 ${nanjing} ${at} 🧳 ${trip} 💰 人均 ¥60 👎 不值`,
  )
})

test('changed words edit the caption; a Moment the site no longer shows is deleted', async () => {
  const { env, calls, sync } = setUpChannel()

  await publish(env)
  await sync()
  await publish(env, { text: '船来了。', updatedAt: '2026-10-01T18:00:00+08:00' })

  assert.deepEqual(await sync(), { posted: 0, edited: 1, deleted: 0 })
  assert.deepEqual(calls.at(-1), {
    method: 'editMessageCaption',
    params: {
      chat_id: '@channel',
      message_id: 100,
      caption: `船来了。\n\n📍 ${nanjing} ${at} 🧳 ${trip}`,
    },
  })

  await publish(env, { text: '船来了。', hidden: true, updatedAt: '2026-10-01T18:10:00+08:00' })

  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 1 })
  assert.deepEqual(calls.at(-1), {
    method: 'deleteMessages',
    params: { chat_id: '@channel', message_ids: [100] },
  })
})

test('a photo swapped for another is replaced in its message, its caption kept with it', async () => {
  const { env, calls, fetched, sync } = setUpChannel()
  const swapped = { ...dockMoment.media[0], uid: '01M3VDBHC1HW3W1Z58ARMSH237' }

  await publish(env)
  await sync()
  await publish(env, {
    text: '船来了。',
    media: [swapped],
    updatedAt: '2026-10-01T18:00:00+08:00',
  })

  assert.deepEqual(await sync(), { posted: 0, edited: 1, deleted: 0 })
  assert.equal(calls.length, 2, 'one call, no repost')
  assert.equal(calls[1].method, 'editMessageMedia')
  assert.equal(calls[1].params.message_id, '100')
  assert.deepEqual(JSON.parse(calls[1].params.media), {
    type: 'photo',
    media: 'attach://file0',
    caption: `船来了。\n\n📍 ${nanjing} ${at} 🧳 ${trip}`,
  })
  assert.ok(calls[1].params.file0 instanceof File)
  assert.equal(
    fetched.at(-1),
    `https://image.hyoban.cc/cdn-cgi/image/width=2560,format=jpeg/moments/01m3vdbhc042d43kwzwe67yp1t/01m3vdbhc1hw3w1z58armsh237.jpg`,
  )
  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 0 }, 'and kept as it is now')
})

test('a planned Moment is posted only once made a real one, and one made planned loses its post', async () => {
  const { env, calls, sync } = setUpChannel()

  await publish(env, { planned: true })

  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 0 })
  assert.equal(calls.length, 0)

  await publish(env, { updatedAt: '2026-10-01T18:00:00+08:00' })

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })

  await publish(env, { planned: true, updatedAt: '2026-10-01T18:10:00+08:00' })

  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 1 })
  assert.equal(calls.at(-1).method, 'deleteMessages')
})

test('a Moment posted that loses its words has its post deleted', async () => {
  const { env, sqlite, calls, sync } = setUpChannel()

  await publish(env)
  await sync()
  sqlite.exec(`
    UPDATE meta SET value = CAST(value AS INTEGER) + 1 WHERE key = 'revision';
    UPDATE entries SET record = json_remove(record, '$.parts.text'),
      rev = (SELECT CAST(value AS INTEGER) FROM meta WHERE key = 'revision')
    WHERE key = '${dockMoment.uid}';
  `)

  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 1 })
  assert.deepEqual(calls.at(-1), {
    method: 'deleteMessages',
    params: { chat_id: '@channel', message_ids: [100] },
  })
})

test('words too long for a caption follow the photos as a message of their own', async () => {
  const { env, calls, sync } = setUpChannel()
  const text = '长'.repeat(1100)

  await publish(env, { text })
  await sync()

  assert.deepEqual(
    calls.map((entry) => entry.method),
    ['sendPhoto', 'sendMessage'],
  )
  assert.equal(calls[0].params.caption, undefined)
  assert.equal(calls[1].params.text, `${text}\n\n📍 ${nanjing} ${at} 🧳 ${trip}`)
})

test('a Moment published before the channel was first synced is never posted', async () => {
  const { env, sqlite, calls, sync } = setUpChannel()

  sqlite.exec(`UPDATE meta SET value = '2999-01-01T00:00:00Z' WHERE key = 'telegram_since'`)
  await publish(env)

  assert.deepEqual(await sync(), { posted: 0, edited: 0, deleted: 0 })
  assert.equal(calls.length, 0)
})

test('a run that fails is picked up by the next; one while another runs leaves the channel alone', async () => {
  const { env, sqlite, telegram, calls, sync } = setUpChannel()

  await publish(env)
  telegram.failing = true

  await assert.rejects(sync())
  telegram.failing = false
  sqlite.exec(`INSERT INTO meta (key, value) VALUES ('telegram_lease', '2999-01-01T00:00:00Z')`)

  assert.equal(await sync(), null)

  sqlite.exec(`DELETE FROM meta WHERE key = 'telegram_lease'`)

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })
  assert.equal(calls.length, 1)
})

test("a photo the image origin won't serve fails the run, so nothing goes half posted", async () => {
  const { env, calls, origin, sync } = setUpChannel()

  await publish(env)
  origin.status = 502

  await assert.rejects(sync(), /answered 502/)
  assert.equal(calls.length, 0)

  origin.status = 200

  assert.deepEqual(await sync(), { posted: 1, edited: 0, deleted: 0 })
})
