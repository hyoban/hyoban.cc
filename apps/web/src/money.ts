// How an amount is written everywhere on the site, as the app writes it
// (apps/android `Money.kt`): two decimals, or none when whole.
export const AMOUNT_DIGITS = {
  maximumFractionDigits: 2,
  minimumFractionDigits: 2,
  trailingZeroDisplay: 'stripIfInteger',
} as const satisfies Intl.NumberFormatOptions

const amountFormatter = new Intl.NumberFormat('zh-CN', AMOUNT_DIGITS)

/** `1,102`, `12.50`: an amount without its currency. */
export function formatAmount(amount: number) {
  return amountFormatter.format(amount)
}

/** `¥1,102` or `¥12.50`, for an amount in yuan. */
export function formatYuan(yuan: number) {
  return `¥${formatAmount(yuan)}`
}
