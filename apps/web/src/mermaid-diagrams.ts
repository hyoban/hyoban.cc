import { render } from 'pele'

/** The site's sans font, which Pele sizes the labels by; `--pele-font` draws them in it. */
const FONT_FAMILY =
  "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', 'Noto Sans', Arial, sans-serif"

const FONT_SIZE = 14

type MarkdownNode = { type: string; children?: MarkdownNode[]; value?: string }

/** A fenced code block: its language, what follows it on the fence, and its text. */
type CodeNode = MarkdownNode & { lang?: string | null; meta?: string | null }

/**
 * A post's ```mermaid blocks, drawn as SVG when the site is built (Pele), in a figure captioned
 * by what follows the language on the fence: ```mermaid 返回事件的流向. Colours come from the
 * site's tokens in CSS, so they follow dark mode; nothing runs in the browser.
 */
export function remarkMermaid() {
  return (tree: MarkdownNode) => {
    let count = 0
    const visit = (node: MarkdownNode) => {
      node.children?.forEach((child, index) => {
        const code = child as CodeNode
        if (code.type === 'code' && code.lang === 'mermaid' && node.children) {
          count += 1
          node.children[index] = {
            type: 'html',
            value: mermaidFigure(code.value ?? '', code.meta, count),
          }
        } else {
          visit(child)
        }
      })
    }
    visit(tree)
  }
}

/** One diagram as a figure, its ids prefixed by [index] so several share a page. */
export function mermaidFigure(
  source: string,
  caption: string | null | undefined,
  index: number,
): string {
  const { svg } = render(source, {
    fontFamily: FONT_FAMILY,
    fontSize: FONT_SIZE,
    idPrefix: `mermaid-${index}`,
  })
  const title = caption?.trim()
  const label = escapeHtml(title || '示意图')
  const accessibleSvg = svg.replace(/^<svg\b/, `<svg role="img" aria-label="${label}"`)
  return `<figure class="diagram">${accessibleSvg}${title ? `<figcaption>${escapeHtml(title)}</figcaption>` : ''}</figure>`
}

function escapeHtml(text: string): string {
  return text.replace(
    /[&<>"]/g,
    (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c] ?? c,
  )
}
