/** The days a trip took: `2026 年 4 月 4 日 – 4 月 5 日`, the later year only when it's another. */
export function formatDayRange(start: string, end: string) {
  const first = formatRecordDate(start.slice(0, 10), [])
  if (start.slice(0, 10) === end.slice(0, 10)) return first
  const last = formatRecordDate(end.slice(0, 10), [])
  return `${first} – ${start.slice(0, 4) === end.slice(0, 4) ? last.replace(/^\d+ 年 /, '') : last}`
}

/** When and where a record was: `2023 年 12 月 13 日 08:45 上海`, the time only when it's known. */
export function formatRecordDate(at: string, places: string[]) {
  const [year, month, day] = at.slice(0, 10).split('-').map(Number)
  const time = at.length > 10 ? ` ${at.slice(11, 16)}` : ''
  return [`${year} 年 ${month} 月 ${day} 日${time}`, ...places].join(' ')
}
