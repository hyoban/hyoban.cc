import type { APIRoute } from 'astro'
import { SITE_DESCRIPTION, SITE_TITLE, SITE_URL } from '@/consts'
import { formatLlmsTxt } from '@/post-markdown'
import { getSortedPosts } from '@/utils'

export const GET: APIRoute = async ({ site }) => {
  const posts = await getSortedPosts()
  const body = formatLlmsTxt({
    title: SITE_TITLE,
    description: SITE_DESCRIPTION,
    siteUrl: site?.toString() ?? SITE_URL,
    posts: posts.map((post) => ({
      title: post.data.title,
      link: post.data.link,
      description: post.data.description,
      pubDate: post.data.pubDate,
    })),
  })

  return new Response(body, {
    headers: {
      'Content-Type': 'text/plain; charset=utf-8',
    },
  })
}
