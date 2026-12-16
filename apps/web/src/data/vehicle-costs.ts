import type { VehicleCharge } from '@hyoban/data-spec'
import { formatYuan } from '../money.ts'
import { getDataRoot, readBills } from './store.ts'

// The site's view of what the car cost, from the ledger's public bills in its categories:
// what each line finally cost, what a stretch of days cost by category, and what fast
// charging cost a kWh, by pairing each DC session with the payment made for it. The year
// review counts an expense spread over days (a year's insurance, the car) on each of them, as
// the app's statistics do (`spreadEntries` in Accounting.kt); change both together. Amounts are
// summed in fen, so yuan with two decimals add up exactly.

export type ExpenseCategory =
  | 'accessories'
  | 'car-wash'
  | 'charging'
  | 'fine'
  | 'inspection'
  | 'insurance'
  | 'maintenance'
  | 'parking'
  | 'purchase'
  | 'repair'
  | 'toll'

/** A payment for the car, in yuan. */
export interface VehicleExpense {
  at: string
  amount: number
  category: ExpenseCategory
  /** The ledger's own subcategory, `快充` in `充电 › 快充`. */
  subcategory?: string
  /** What its refunds brought back of `amount`. */
  refunded?: number
  /** The first and last day it is for, both included; without a last, every day up to today. */
  spread?: { from: string; to?: string }
}

/** The ledger's top-level categories that are the car's, and what each is here. */
const LEDGER_CATEGORIES: Record<string, ExpenseCategory> = {
  修车: 'repair',
  停车: 'parking',
  保养: 'maintenance',
  充电: 'charging',
  洗车: 'car-wash',
  罚单: 'fine',
  车品: 'accessories',
  车检: 'inspection',
  车险: 'insurance',
  购车: 'purchase',
  过路费: 'toll',
}

/** The ledger's subcategory of charging paid at a public charger. */
const FAST_CHARGING = '快充'

export const CATEGORY_LABELS: Record<ExpenseCategory, string> = {
  accessories: '车品',
  'car-wash': '洗车',
  charging: '充电',
  fine: '罚单',
  inspection: '车检',
  insurance: '保险',
  maintenance: '保养',
  parking: '停车',
  purchase: '购车',
  repair: '维修',
  toll: '过路费',
}

/** What it costs to drive the car, as against owning it: per kilometre, these. */
export const RUNNING_CATEGORIES: readonly ExpenseCategory[] = [
  'charging',
  'toll',
  'parking',
  'car-wash',
  'maintenance',
  'repair',
  'inspection',
]

/** What a trip spends on the road. */
export const TRIP_CATEGORIES: readonly ExpenseCategory[] = ['toll', 'charging', 'parking']

/** What a kWh costs at the home charger, where every slow charge is, at its off-peak rate, in yuan. */
export const HOME_KWH_YUAN = 0.3353

const ledgers = new Map<string, VehicleExpense[]>()

/**
 * The public bills in yuan the car's categories hold, oldest first; read once per root. A
 * site whose ledger has none of them shows no costs.
 */
export function readVehicleExpenses(root = getDataRoot()): VehicleExpense[] {
  let expenses = ledgers.get(root)
  if (!expenses) {
    expenses = readBills(root)
      .flatMap((bill) => {
        const [top, subcategory] = (bill.category ?? '').split(' › ')
        const category = LEDGER_CATEGORIES[top ?? '']
        return bill.kind === 'expense' && bill.currency === 'CNY' && category
          ? [
              {
                amount: bill.amount,
                at: bill.at,
                category,
                ...(subcategory ? { subcategory } : {}),
                ...(bill.refunded ? { refunded: bill.refunded } : {}),
                ...(bill.spreadFrom
                  ? {
                      spread: {
                        from: bill.spreadFrom,
                        ...(bill.spreadTo ? { to: bill.spreadTo } : {}),
                      },
                    }
                  : {}),
              },
            ]
          : []
      })
      .sort((first, second) => Date.parse(first.at) - Date.parse(second.at))
    ledgers.set(root, expenses)
  }
  return expenses
}

const toFen = (yuan: number) => Math.round(yuan * 100)

/** What an expense cost in fen: what was paid less what came back for it. */
export function getExpenseFen(expense: VehicleExpense) {
  return toFen(expense.amount) - toFen(expense.refunded ?? 0)
}

const DAY_MS = 86_400_000

/**
 * The expenses with each one spread over days as a line for every one of them through `today`,
 * holding that day's share of what it finally cost; the rest stay whole on the day they were
 * paid. The shares of all its days add up to it to the fen.
 */
export function spreadExpenses(
  expenses: readonly VehicleExpense[],
  today: string,
): VehicleExpense[] {
  return expenses.flatMap((expense) => {
    const { refunded = 0, spread, ...paid } = expense
    if (!spread) return [expense]
    const first = Date.parse(spread.from)
    const last = Date.parse(spread.to ?? (spread.from > today ? spread.from : today))
    if (last < first) return [expense]

    const days = Math.round((last - first) / DAY_MS) + 1
    const counted = Math.min(days, Math.round((Date.parse(today) - first) / DAY_MS) + 1)
    // What falls before a day, rounded down for the payment and its refunds apart, as the app does.
    const before = (day: number) =>
      Math.floor((toFen(expense.amount) * day) / days) - Math.floor((toFen(refunded) * day) / days)

    return Array.from({ length: Math.max(counted, 0) }, (_, day) => ({
      ...paid,
      amount: (before(day + 1) - before(day)) / 100,
      at: new Date(first + day * DAY_MS).toISOString().slice(0, 10),
    }))
  })
}

export interface CostBreakdown {
  /** In fen. */
  total: number
  /** Each category's cost in fen, most first; a category that cost nothing is left out. */
  categories: { category: ExpenseCategory; fen: number }[]
}

/** The cost of the lines in `categories`, or of every line, by category. */
export function getCostBreakdown(
  expenses: readonly VehicleExpense[],
  categories?: readonly ExpenseCategory[],
): CostBreakdown {
  const byCategory = new Map<ExpenseCategory, number>()

  for (const expense of expenses) {
    if (categories && !categories.includes(expense.category)) continue
    const fen = getExpenseFen(expense)
    if (fen !== 0) byCategory.set(expense.category, (byCategory.get(expense.category) ?? 0) + fen)
  }

  const list = [...byCategory]
    .filter(([, fen]) => fen > 0)
    .map(([category, fen]) => ({ category, fen }))
    .sort((first, second) => second.fen - first.fen)

  return { categories: list, total: list.reduce((total, { fen }) => total + fen, 0) }
}

/** The lines on the days from `start` to `end`, both `YYYY-MM-DD` and inclusive. */
export function getExpensesBetween(
  expenses: readonly VehicleExpense[],
  start: string,
  end: string,
) {
  return expenses.filter((expense) => {
    const date = expense.at.slice(0, 10)
    return start <= date && date <= end
  })
}

/** A payment can come this long before a session starts, for a charger paid up front. */
const PAID_BEFORE_MS = 30 * 60_000
/** Or this long after it ends, when the app settles or it was noted down later. */
const PAID_AFTER_MS = 3 * 3_600_000

export interface ChargePayment {
  charge: VehicleCharge
  payment: VehicleExpense
}

/**
 * Each DC session with the fast-charging payment made for it, oldest first. A payment
 * counts between half an hour before a session started and three hours after it ended,
 * and the session and payment closest to the session's end pair first, so a session paid
 * with a charge card or points, which has no payment of its own, doesn't take the next
 * one's.
 */
export function pairChargePayments(
  charges: readonly VehicleCharge[],
  expenses: readonly VehicleExpense[],
): ChargePayment[] {
  const payments = expenses.filter((expense) => expense.subcategory === FAST_CHARGING)
  const candidates: (ChargePayment & { gap: number })[] = []

  for (const charge of charges) {
    if (charge.type !== 'DC') continue
    const start = Date.parse(charge.startedAt)
    const end = start + charge.durationSeconds * 1000

    for (const payment of payments) {
      const at = Date.parse(payment.at)
      if (at >= start - PAID_BEFORE_MS && at <= end + PAID_AFTER_MS) {
        candidates.push({ charge, gap: Math.abs(at - end), payment })
      }
    }
  }

  const paired = new Set<VehicleCharge>()
  const taken = new Set<VehicleExpense>()
  const pairs: ChargePayment[] = []

  for (const { charge, payment } of candidates.sort((first, second) => first.gap - second.gap)) {
    if (paired.has(charge) || taken.has(payment)) continue
    paired.add(charge)
    taken.add(payment)
    pairs.push({ charge, payment })
  }

  return pairs.sort((first, second) =>
    first.charge.startedAt.localeCompare(second.charge.startedAt),
  )
}

/** What the paired sessions took and cost together, and so the yuan a kWh. */
export function getChargePrice(pairs: readonly ChargePayment[]) {
  const energyWh = pairs.reduce((total, { charge }) => total + charge.energyWh, 0)
  const fen = pairs.reduce((total, { payment }) => total + getExpenseFen(payment), 0)
  return {
    count: pairs.length,
    energyWh,
    fen,
    yuanPerKwh: energyWh > 0 ? fen / 100 / (energyWh / 1000) : undefined,
  }
}

const centFormatter = new Intl.NumberFormat('zh-CN', {
  maximumFractionDigits: 2,
  minimumFractionDigits: 2,
})

/** `¥1,102` or `¥12.50`, for fen. */
export function formatFen(fen: number) {
  return formatYuan(fen / 100)
}

/** `¥0.58`, for a rate in yuan. */
export function formatRate(yuan: number) {
  return `¥${centFormatter.format(yuan)}`
}
