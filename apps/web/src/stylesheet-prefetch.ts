import { readdir, readFile, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import type { AstroIntegration } from 'astro'

// Astro gives each kind of page its own stylesheets (the map's, the year's, the calendar's), and
// the ClientRouter waits for a page's stylesheets before it swaps to it: a first visit to another
// kind of page waited a round trip more for them. Folding them all into the one every page links
// would put the map's 17 KB on every first load. Instead each page, once loaded, prefetches the
// stylesheets it doesn't link, so whichever page is next finds its stylesheets cached (they are
// immutable, public/_headers). Not before: prefetch links in the head went out with the page's
// own stylesheet and could reach it first on the same connection, holding its first paint.

const stylesheetPattern = /<link rel="stylesheet" href="(\/_astro\/[^"]+\.css)">/g

/** The site's own stylesheets a page links. */
export function getStylesheets(html: string) {
  return new Set(Array.from(html.matchAll(stylesheetPattern), ([, href]) => href!))
}

/** The page, prefetching once loaded each of the stylesheets it doesn't link. */
export function addStylesheetPrefetches(html: string, stylesheets: ReadonlySet<string>) {
  // A fragment (a drawer's Moments) has no head of its own.
  if (!html.includes('</head>')) return html

  const linked = getStylesheets(html)
  const hrefs = [...stylesheets].filter((href) => !linked.has(href))
  if (!hrefs.length) return html

  const script = `<script>addEventListener('load',()=>{for(const href of ${JSON.stringify(hrefs)})document.head.append(Object.assign(document.createElement('link'),{rel:'prefetch',href}))},{once:true})</script>`
  return html.replace('</head>', `${script}</head>`)
}

/** Has every built page prefetch, once loaded, the stylesheets the others link. */
export function stylesheetPrefetch(): AstroIntegration {
  return {
    name: 'hyoban:stylesheet-prefetch',
    hooks: {
      'astro:build:done': async ({ dir, logger }) => {
        const root = fileURLToPath(dir)
        const files = (await readdir(root, { recursive: true }))
          .filter((file) => file.endsWith('.html'))
          .map((file) => join(root, file))
        const pages = await Promise.all(
          files.map(async (file) => ({ file, html: await readFile(file, 'utf8') })),
        )
        const stylesheets = new Set(pages.flatMap(({ html }) => [...getStylesheets(html)]))

        await Promise.all(
          pages.map(async ({ file, html }) => {
            const next = addStylesheetPrefetches(html, stylesheets)
            if (next !== html) await writeFile(file, next)
          }),
        )
        logger.info(`Prefetched ${stylesheets.size} stylesheets across ${pages.length} pages`)
      },
    },
  }
}
