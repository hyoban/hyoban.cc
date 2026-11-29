import { describe, expect, it } from 'vite-plus/test'
import { addStylesheetPrefetches, getStylesheets } from './stylesheet-prefetch.ts'

const home = '<head><link rel="stylesheet" href="/_astro/Layout.a.css"></head><body></body>'
const map =
  '<head><link rel="stylesheet" href="/_astro/Layout.a.css"><link rel="stylesheet" href="/_astro/CalendarMap.b.css"></head>'

describe('addStylesheetPrefetches', () => {
  const stylesheets = new Set([...getStylesheets(home), ...getStylesheets(map)])

  it('prefetches the stylesheets a page does not link', () => {
    expect(addStylesheetPrefetches(home, stylesheets)).toBe(
      '<head><link rel="stylesheet" href="/_astro/Layout.a.css"><link rel="prefetch" href="/_astro/CalendarMap.b.css"></head><body></body>',
    )
  })

  it('leaves a page that links them all', () => {
    expect(addStylesheetPrefetches(map, stylesheets)).toBe(map)
  })

  it('leaves a fragment without a head', () => {
    expect(addStylesheetPrefetches('<ul></ul>', stylesheets)).toBe('<ul></ul>')
  })
})
