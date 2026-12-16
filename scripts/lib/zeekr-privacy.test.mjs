import assert from 'node:assert/strict'
import { test } from 'vite-plus/test'

import { captures } from './zeekr-fixtures.mjs'
import { assertPublicZeekrCapture, redactZeekrCapture } from './zeekr-privacy.mjs'

const { history, current } = captures

test('a redacted capture stays as it is and passes', () => {
  for (const source of [history, current]) {
    assert.doesNotThrow(() => assertPublicZeekrCapture(source))
    assert.deepEqual(redactZeekrCapture(source), source)
  }
})

test('removes identities, access links, vehicle state and unrelated phone pages', () => {
  const raw = structuredClone(history)
  raw.car = { location: 'private address', name: 'private name' }
  raw.energy = { battery_percent: 70 }
  raw.trips.months[0].share_url = 'https://example.test/?key=secret'
  Object.assign(raw.trips.months[0].share_data, {
    userPhone: '155****1234',
    avatar: 'https://example.test/avatar',
    carPicUrl: 'https://example.test/car',
    vin: 'private-vin',
  })
  raw.raw_screens = [
    { sequence: 1, raw_text: ['爱车', 'private address'] },
    { sequence: 2, raw_text: ['行程统计', 'drive.abcdef', '3516', 'km'] },
  ]
  const clean = redactZeekrCapture(raw)
  assert.equal(clean.car, undefined)
  assert.equal(clean.energy, undefined)
  assert.equal(clean.trips.months[0].share_url, undefined)
  for (const key of ['userPhone', 'avatar', 'carPicUrl', 'vin'])
    assert.equal(clean.trips.months[0].share_data[key], undefined)
  assert.deepEqual(clean.raw_screens, [{ sequence: 2, raw_text: ['行程统计', '3516', 'km'] }])
  assert.deepEqual(clean.trips.months[0].daily, history.trips.months[0].daily)
  assert.deepEqual(clean.charging, history.charging)
  assert.throws(() => assertPublicZeekrCapture(raw), /non-public/)
})

test('rejects credentials or free-form identity text inserted into statistical fields', () => {
  for (const value of [
    'https://example.test/?key=secret',
    '155****1234',
    '13800138000',
    'private address',
  ]) {
    const raw = structuredClone(history)
    raw.trips.months[0].share_data.yearMonth = value
    assert.throws(() => redactZeekrCapture(raw), /text/)
  }
})

test('does not accept unredacted files even when their numbers are valid', () => {
  const raw = structuredClone(current)
  delete raw.redacted
  assert.throws(() => assertPublicZeekrCapture(raw), /explicitly redacted/)
})
