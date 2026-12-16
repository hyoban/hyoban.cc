import assert from 'node:assert/strict'
import { test } from 'vite-plus/test'

import { vehicleMonthSchema } from '@hyoban/data-spec'
import { convertZeekrCaptures, scale } from './zeekr-data.mjs'
import { DEVICE_ID, captures, registerCapture } from './zeekr-fixtures.mjs'

const history = registerCapture(captures.history, 'history')
const current = registerCapture(captures.current, 'current')
const inputs = [history, current]
const converted = convertZeekrCaptures(inputs)
const month = (key, result = converted) => result.files.get(`months/${DEVICE_ID}/${key}.json`)
const sum = (rows, field) => rows.reduce((total, row) => total + row[field], 0)

function revised(raw, change) {
  const copy = structuredClone(raw)
  change(copy)
  return registerCapture(copy, 'revision')
}

test('converts every registered source', () => {
  assert.deepEqual(converted.validation.counts, {
    captures: 2,
    months: 3,
    days: 7,
    chargingSessions: 3,
    monthlyAssistance: 1,
    cumulativeAssistance: 1,
  })
  assert.deepEqual(
    converted.validation.checks.filter((check) => !check.passed),
    [],
  )
})

test('preserves mixed historical energy and missing splits instead of manufacturing zeroes', () => {
  const [split, legacy] = month('2024-11').days
  assert.equal(split.drivingEnergyWh, 15000)
  assert.equal(split.parkedEnergyWh, 1000)
  assert.equal(legacy.energyWh, 20500)
  assert.equal(legacy.distanceMeters, 120000)
  assert.ok(!('drivingEnergyWh' in legacy))
  assert.ok(!('parkedEnergyWh' in legacy))
  assert.equal(month('2024-08').report.reportedConsumption.basis, 'driving_and_parked')
  assert.equal(month('2024-11').report.reportedConsumption.basis, 'driving')
  assert.ok(!('charging' in month('2024-08')))
})

test('current month retains actual chart dates and separate charging totals', () => {
  const record = month('2024-12')
  assert.equal(record.report.distanceMeters, 40000)
  assert.equal(record.report.energyWh, 7500)
  assert.equal(record.charging.reported.energyWh, 30000)
  assert.equal(sum(record.days, 'durationSeconds'), 3000)
  assert.equal(sum(record.days, 'parkedEnergyWh'), 1500)
  assert.deepEqual(
    record.days.map((row) => row.date),
    ['2024-12-05', '2024-12-07'],
  )
  assert.ok(!('durationSeconds' in record.report))
  assert.ok(!('assistedDriving' in record))
  assert.equal(record.charging.sessions[0].startedAt, '2024-12-05T22:00+08:00')
  assert.equal(record.charging.sessions[0].durationSeconds, 25200)
  for (const key of ['status', 'periodState', 'batteryPercent', 'location', 'rangeKm'])
    assert.ok(!(key in record))
})

test('keeps duplicate charging rows with distinct evidence and does not append on reimport', () => {
  const [first, second, ...rest] = month('2024-11').charging.sessions
  assert.equal(rest.length, 0)
  assert.equal(first.startedAt, second.startedAt)
  assert.equal(first.energyWh, second.energyWh)
  assert.notEqual(first.source.pointer, second.source.pointer)
  const repeated = convertZeekrCaptures([...inputs, ...inputs])
  assert.deepEqual([...repeated.files], [...converted.files])
})

test('latest report replaces only its own section, retaining older daily and charging sources', () => {
  const next = revised(captures.current, (raw) => {
    raw.captured_at = '2024-12-17T08:00:00+08:00'
    delete raw.trips.daily
    delete raw.charging
  })
  const result = convertZeekrCaptures([next, ...inputs])
  const record = month('2024-12', result)
  assert.equal(record.capturedAt, '2024-12-17T08:00:00+08:00')
  assert.deepEqual(record.days, month('2024-12').days)
  assert.deepEqual(record.charging, month('2024-12').charging)
  assert.equal(
    record.sources.find((source) => source.pointer === '/trips/report').captureId,
    next.sha256,
  )
  assert.equal(result.validation.counts.chargingSessions, 3)
})

test('records original energy discrepancies without changing either side', () => {
  const record = month('2024-11')
  assert.equal(record.report.energyWh, 46200)
  assert.equal(sum(record.days, 'energyWh'), 46500)
  assert.deepEqual(
    converted.validation.warnings
      .filter((warning) => warning.differenceWh !== undefined)
      .map((warning) => warning.differenceWh),
    [300],
  )
})

test('rejects changed raw bytes and detects parsed daily values that disagree with raw share arrays', () => {
  assert.throws(
    () => convertZeekrCaptures([{ ...history, bytes: Buffer.from('{}') }]),
    /SHA-256 mismatch/,
  )
  const bad = revised(captures.history, (raw) => {
    raw.trips.months[0].daily[0].energy_kwh += 1
  })
  const result = convertZeekrCaptures([bad])
  assert.ok(
    result.validation.checks.some((check) => check.name === 'energy_source_Wh' && !check.passed),
  )
})

test('requires tooltip evidence for clicked daily data', () => {
  const bad = revised(captures.current, (raw) => {
    raw.raw_screens = []
  })
  const result = convertZeekrCaptures([bad])
  assert.ok(
    result.validation.checks.some((check) => check.name === 'energy_tooltip' && !check.passed),
  )
})

test('schemas reject invalid dates, duplicate dates and charging sessions outside the month', () => {
  const record = structuredClone(month('2024-12'))
  assert.equal(vehicleMonthSchema.safeParse(record).success, true)
  record.days.push(record.days[0])
  assert.equal(vehicleMonthSchema.safeParse(record).success, false)
  record.days.pop()
  record.days[0].date = '2024-02-30'
  assert.equal(vehicleMonthSchema.safeParse(record).success, false)
  record.days = []
  record.charging.sessions[0].startedAt = '2024-11-30T08:00+08:00'
  assert.equal(vehicleMonthSchema.safeParse(record).success, false)
})

test('unit conversions preserve precision and reject invalid source quantities', () => {
  assert.equal(scale(0.1, 1000), 100)
  assert.equal(scale(4.6, 3600), 16560)
  assert.throws(() => scale(0.0001, 1000), /cannot be represented/)
  assert.throws(() => scale(-1, 1000), /Invalid quantity/)
})
