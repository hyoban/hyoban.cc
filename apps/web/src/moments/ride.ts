import type { RecordRide } from '@/data/store'

/** A ride's line in a trip's conversation, as the app's way line says it. */
export type RideLine = {
  icon: string
  /** The way and its number: `飞机 MU5101`. */
  title: string
  /** Who runs it and when it was due: `东方航空 08:00–10:30`. */
  detail?: string
  /** How far, `1,200 公里`, or nothing. */
  value: string
}

const WAYS: Record<RecordRide['by'], [icon: string, name: string]> = {
  bike: ['i-lucide-route', '骑车'],
  bus: ['i-lucide-bus', '公交'],
  drive: ['i-lucide-car-front', '开车'],
  ferry: ['i-lucide-ship', '轮渡'],
  metro: ['i-lucide-tram-front', '地铁'],
  plane: ['i-lucide-plane', '飞机'],
  train: ['i-lucide-train-front', '火车'],
  walk: ['i-lucide-route', '步行'],
}

const distanceFormatter = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 })

/** A stamp's time of day, `HH:mm`, as it was there. */
const clock = (at: string | undefined) => (at && at.length > 10 ? at.slice(11, 16) : undefined)

export function rideLine(ride: RecordRide): RideLine {
  const [icon, name] = WAYS[ride.by]
  const departs = clock(ride.departs)
  const arrives = clock(ride.arrives)
  const times = departs && arrives ? `${departs}–${arrives}` : (departs ?? arrives)
  const detail = [ride.operator, times].filter(Boolean).join(' ')

  return {
    icon,
    title: [name, ride.number].filter(Boolean).join(' '),
    ...(detail ? { detail } : {}),
    value: ride.distanceKm === undefined ? '' : `${distanceFormatter.format(ride.distanceKm)} 公里`,
  }
}
