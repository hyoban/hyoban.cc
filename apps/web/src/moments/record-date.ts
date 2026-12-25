/** When and where a record was: `2023 年 12 月 13 日 08:45 上海`, the time only when it's known. */
export function formatRecordDate(at: string, places: string[]) {
  const [year, month, day] = at.slice(0, 10).split('-').map(Number)
  const time = at.length > 10 ? ` ${at.slice(11, 16)}` : ''
  return [`${year} 年 ${month} 月 ${day} 日${time}`, ...places].join(' ')
}
