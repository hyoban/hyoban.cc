export type MarkdownSourceEntry = {
  title: string
  link: string
  description: string
  body: string
  pubDate?: Date | undefined
}

const FENCED_CODE_BLOCK =
  /((?:^|\n)(?:`{3,}|~{3,})[^\n]*\n[\s\S]*?\n(?:`{3,}|~{3,})[^\S\n]*(?=\n|$))/g

/**
 * Strips presentation-only HTML from a post's markdown (inline SVGs, video tags and folded
 * details wrappers) so an agent or plain-text reader gets concise, complete markdown without
 * losing captions, URLs or fenced code blocks.
 */
export function cleanMarkdownForAgents(body: string): string {
  const parts = body.split(FENCED_CODE_BLOCK)
  return parts
    .map((part, index) => (index % 2 === 1 ? part : transformProseHtml(part)))
    .join('')
    .replaceAll(/\n{3,}/g, '\n\n')
    .trim()
}

function transformProseHtml(text: string): string {
  return text
    .replaceAll(/<figure\s+class="diagram">([\s\S]*?)<\/figure>/g, (_match, inner: string) =>
      formatDiagramFigure(inner),
    )
    .replaceAll(/<figure\s+class="video">([\s\S]*?)<\/figure>/g, (_match, inner: string) =>
      formatVideoFigure(inner),
    )
    .replaceAll(
      /<details>\s*<summary>([\s\S]*?)<\/summary>\s*/g,
      (_match, summary: string) => `**${summary.trim()}**\n\n`,
    )
    .replaceAll(/\s*<\/details>/g, '')
}

function formatDiagramFigure(inner: string): string {
  const caption = extractTagText(inner, 'figcaption')
  const ariaLabel = inner.match(/<svg\b[^>]*\baria-label="([^"]+)"/)?.[1]?.trim()
  const lines: string[] = []
  if (caption) lines.push(`> [图示] ${caption}`)
  if (ariaLabel && ariaLabel !== caption) {
    lines.push(caption ? `> ${ariaLabel}` : `> [图示] ${ariaLabel}`)
  }
  return lines.join('\n')
}

function formatVideoFigure(inner: string): string {
  const src = inner.match(/<video\b[^>]*\bsrc="([^"]+)"/)?.[1]?.trim()
  const caption = extractTagText(inner, 'figcaption')
  if (caption && src) return `> [视频] ${caption}（${src}）`
  if (caption) return `> [视频] ${caption}`
  if (src) return `> [视频] ${src}`
  return ''
}

function extractTagText(html: string, tag: string): string | undefined {
  const value = html.match(new RegExp(`<${tag}\\b[^>]*>([\\s\\S]*?)<\\/${tag}>`))?.[1]
  return value?.replaceAll(/<[^>]+>/g, '').trim() || undefined
}

function formatIsoDate(date: Date): string {
  const formatter = new Intl.DateTimeFormat('en-CA', {
    day: '2-digit',
    month: '2-digit',
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
  })
  return formatter.format(date)
}

/** Formats one post or page as a standalone Markdown document with canonical metadata. */
export function formatEntryMarkdown(entry: MarkdownSourceEntry, siteUrl: string): string {
  const base = siteUrl.replace(/\/$/, '')
  const meta = [`- URL: ${base}/${entry.link}/`]
  if (entry.pubDate) meta.push(`- Published: ${formatIsoDate(entry.pubDate)}`)
  meta.push(`- Description: ${entry.description}`)
  const body = cleanMarkdownForAgents(entry.body)
  return `# ${entry.title}\n\n${meta.join('\n')}\n\n${body}\n`
}

/** Formats `/llms.txt`, pointing agents to the site's clean `.md` endpoints. */
export function formatLlmsTxt(options: {
  title: string
  description: string
  siteUrl: string
  posts: Array<Pick<MarkdownSourceEntry, 'title' | 'link' | 'description' | 'pubDate'>>
}): string {
  const base = options.siteUrl.replace(/\/$/, '')
  const lines = [
    `# ${options.title}`,
    '',
    `> ${options.description}`,
    '',
    'Every post is also published as plain Markdown at `/<slug>.md` (with inline SVGs replaced by descriptions and folded code expanded).',
    '',
    '## Posts',
    '',
    ...options.posts.map((post) => {
      const date = post.pubDate ? ` (${formatIsoDate(post.pubDate)})` : ''
      return `- [${post.title}](${base}/${post.link}.md): ${post.description}${date}`
    }),
    '',
  ]
  return lines.join('\n')
}
