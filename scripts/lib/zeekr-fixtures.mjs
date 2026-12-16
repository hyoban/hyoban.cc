import { canonicalJson, hashBytes } from './zeekr-data.mjs'

// Made-up car captures for the tests, in the redacted shape `vp run zeekr:prepare` writes: one
// of two complete months read from share reports, and one of a month still in progress, read
// by tapping the charts.

export const DEVICE_ID = 'test-car'

function shareMonth(month, rows, { report, share, label }) {
  const split = rows.map((row) => row.driving !== undefined)
  const days = rows.map((row) => row.day)

  return {
    month,
    report: { ...report, raw_text: [label] },
    daily: rows.map((row) => ({
      date: `${month}-${String(row.day).padStart(2, '0')}`,
      distance_km: row.km,
      duration_min: row.minutes,
      energy_kwh: row.energy ?? row.driving + row.parked,
      ...(row.driving !== undefined && {
        energy_driving_kwh: row.driving,
        energy_parked_kwh: row.parked,
      }),
    })),
    share_data: {
      yearMonth: month,
      mileage: report.distance_km,
      electricityConsumed: report.energy_kwh,
      dailyMileageX: days,
      dailyMileageY: rows.map((row) => row.km),
      drivingTimeX: days,
      drivingTimeY: rows.map((row) => row.minutes),
      ecx: days,
      ecy: rows.map((row) => row.energy ?? 0),
      ...(split.some(Boolean) && {
        dynamicEcY: rows.map((row) => row.driving ?? 0),
        staticEcY: rows.map((row) => row.parked ?? 0),
      }),
      ...share,
    },
  }
}

const history = {
  redacted: true,
  captured_at: '2024-12-01T09:00:00',
  trips: {
    months: [
      // The oldest reports have one energy figure a day, driving and parked together.
      shareMonth(
        '2024-08',
        [
          { day: 10, km: 30, minutes: 45, energy: 6 },
          { day: 12, km: 20, minutes: 30, energy: 4 },
        ],
        {
          report: { distance_km: 50, energy_kwh: 10, consumption_kwh_per_100km: 20 },
          label: '*含动态及静态电耗',
        },
      ),
      // A legacy day among split ones, and days adding up to 0.3 kWh more than the report.
      shareMonth(
        '2024-11',
        [
          { day: 3, km: 100, minutes: 90, driving: 15, parked: 1 },
          { day: 6, km: 120, minutes: 100, energy: 20.5 },
          { day: 9, km: 50, minutes: 60, driving: 8, parked: 2 },
        ],
        {
          report: {
            distance_km: 270,
            energy_kwh: 46.2,
            consumption_kwh_per_100km: 16,
            charges: 3,
          },
          share: { normalChargeNum: 1, fastChargeNum: 2 },
          label: '平均动态百公里电耗',
        },
      ),
    ],
  },
  charging: {
    months: [
      // One session the app lists twice.
      {
        month: '2024-11',
        count: 2,
        kwh: 20,
        sessions: Array.from({ length: 2 }, () => ({
          type: 'DC',
          kwh: 10,
          start: '2024-11-06T12:00',
          duration_min: 9,
          duration_text: '9分钟',
        })),
        raw_text: ['11月 充电2次 共20kWh'],
      },
    ],
  },
  assisted_driving: {
    periods: ['since_delivery', '2024-11'].map((period) => ({
      period,
      total_km: 100,
      total_h: 2,
      nzp_km: 60,
      nzp_h: 1,
      acc_lcc_km: 40,
      acc_lcc_h: 1,
      parking_assists: 3,
      parking_assist_avg_s: 30,
      raw_text: ['NZP', 'ACC/LCC'],
    })),
  },
}

const current = {
  redacted: true,
  captured_at: '2024-12-16T20:00:00+08:00',
  month: '2024-12',
  trips: {
    report: {
      distance_km: 40,
      energy_kwh: 7.5,
      driving_energy_kwh: 6,
      consumption_kwh_per_100km: 15,
      raw_text: ['平均动态百公里电耗'],
    },
    daily: [
      {
        date: '2024-12-05',
        distance_km: 40,
        duration_min: 50,
        energy_kwh: 7,
        energy_driving_kwh: 6,
        energy_parked_kwh: 1,
      },
      {
        date: '2024-12-07',
        distance_km: 0,
        duration_min: 0,
        energy_kwh: 0.5,
        energy_driving_kwh: 0,
        energy_parked_kwh: 0.5,
      },
    ],
  },
  charging: {
    month: '2024-12',
    count: 1,
    kwh: 30,
    sessions: [
      {
        type: 'AC',
        kwh: 30,
        start: '2024-12-05T22:00',
        duration_min: 420,
        duration_text: '7小时',
      },
    ],
    raw_text: ['12月 充电1次 共30kWh'],
  },
  raw_screens: [
    ['40km\n12-5', '50min\n12-5', '12-5', '静态电耗', '1kWh', '动态电耗', '6kWh'],
    ['0km\n12-7', '0min\n12-7', '12-7', '静态电耗', '0.5kWh'],
  ].map((texts, index) => ({ sequence: index + 1, raw_text: ['行程统计', ...texts] })),
}

export const captures = { history, current }

/** A capture as the converter takes it: its bytes, registered by their hash. */
export function registerCapture(raw, file) {
  const bytes = Buffer.from(canonicalJson(raw))

  return {
    file: `sources/${file}.json`,
    deviceId: DEVICE_ID,
    timezone: 'Asia/Shanghai',
    offset: '+08:00',
    bytes,
    sha256: hashBytes(bytes),
  }
}
