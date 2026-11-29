import { describe, expect, it } from 'vite-plus/test'
import { addStylesheetPrefetches, getStylesheets } from './stylesheet-prefetch.ts'

const home = '<head><link rel="stylesheet" href="/_astro/Layout.a.css"></head><body></body>'
const map =
  '<head><link rel="stylesheet" href="/_astro/Layout.a.css"><link rel="stylesheet" href="/_astro/CalendarMap.b.css"></head>'

describe('addStylesheetPrefetches', () => {
  const stylesheets = new Set([...getStylesheets(home), ...getStylesheets(map)])

  it('prefetches, once loaded, the stylesheets a page does not link', () => {
    const html = addStylesheetPrefetches(home, stylesheets)

    expect(html).toContain(`addEventListener('load'`)
    expect(html).toContain('["/_astro/CalendarMap.b.css"]')
    expect(html).not.toContain('<link rel="prefetch"')
    expect(html.indexOf('<script>')).toBeLessThan(html.indexOf('</head>'))
  })

  it('leaves a page that links them all', () => {
    expect(addStylesheetPrefetches(map, stylesheets)).toBe(map)
  })

  it('leaves a fragment without a head', () => {
    expect(addStylesheetPrefetches('<ul></ul>', stylesheets)).toBe('<ul></ul>')
  })
})
