import type { APIRoute } from 'astro'
import { SITE_URL } from '@/consts'
import { formatEntryMarkdown } from '@/post-markdown'
import { getMarkdownEntries, type MarkdownEntry } from '@/utils'

export async function getStaticPaths() {
  const entries = (await getMarkdownEntries()).filter((entry) => entry.data.link !== 'use')
  return entries.map((entry) => ({
    params: { slug: entry.data.link },
    props: { entry },
  }))
}

export const GET: APIRoute = ({ props, site }) => {
  const { entry } = props as { entry: MarkdownEntry }
  const markdown = formatEntryMarkdown(
    {
      title: entry.data.title,
      link: entry.data.link,
      description: entry.data.description,
      body: entry.body ?? '',
      pubDate: entry.collection === 'posts' ? entry.data.pubDate : undefined,
    },
    site?.toString() ?? SITE_URL,
  )

  return new Response(markdown, {
    headers: {
      'Content-Type': 'text/markdown; charset=utf-8',
    },
  })
}
