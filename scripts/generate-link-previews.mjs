import { execFile as execFileCallback } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync } from 'node:fs'
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { setTimeout } from 'node:timers/promises'
import { promisify } from 'node:util'

import pLimit from 'p-limit'
import sharp from 'sharp'

import { getPreviewKey } from '../apps/web/src/post-links.ts'
import { uploadR2Object } from './lib/r2-assets.mjs'

// Records what the pages on Bilibili, GitHub and YouTube that articles link to show in their
// previews (LinkPreviews.astro), so neither a build nor a reader asks those sites for anything.
// Fetches only new links, or every one with --force, or with --force=<text> those whose key has
// it. Images stay in .artifacts/link-previews, marked pending and shown only by the dev server,
// until --upload puts them on R2. GitHub is read with the gh command, signed in.
const force = process.argv.find((argument) => /^--force(=|$)/.test(argument))
const forced = force?.split('=')[1] ?? ''
const upload = process.argv.includes('--upload')

const root = fileURLToPath(new URL('../', import.meta.url))
const contentRoot = join(root, 'apps/web/src/content')
const manifestPath = join(root, 'apps/web/src/data/link-previews.json')
const imagesRoot = join(root, '.artifacts/link-previews')
const { assets } = JSON.parse(await readFile(join(root, 'site.config.json'), 'utf8'))

const USER_AGENT =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36'
// Twice the size the card shows them at.
const COVER = { width: 560 }
const AVATAR = { height: 96, width: 96 }
// Links in listings aren't links on the page.
const CODE_BLOCKS = /^(`{3,}|~{3,})[^\n]*\n[\s\S]*?^\1[^\S\n]*$/gm
// Bilibili's answer for a user who has pinned no video.
const NOTHING_PINNED = 53016

const execFile = promisify(execFileCallback)

// How each site is read, by what follows it in a key, and how many links at once. Bilibili turns
// quick requests away.
const sites = {
  bilibili: { fetch: fetchBilibili, limit: pLimit(1), pause: 500 },
  github: { fetch: fetchGitHub, limit: pLimit(5), pause: 0 },
  youtube: { fetch: fetchYouTube, limit: pLimit(1), pause: 0 },
}

const previous = existsSync(manifestPath) ? JSON.parse(await readFile(manifestPath, 'utf8')) : {}
let fetched = 0

const records = await Promise.all(
  (await readLinkedKeys()).map((key) => {
    if (previous[key] && !(force && key.includes(forced))) return [key, previous[key]]
    const { limit } = sites[key.split('/')[0]]
    return limit(async () => [key, await fetchPreview(key)])
  }),
)
const manifest = Object.fromEntries(records.filter(([, preview]) => preview))

await writeManifest()

if (upload) {
  for (const image of getPendingImages(manifest)) {
    const result = await uploadR2Object({
      bucket: assets.bucket,
      file: join(imagesRoot, image.key),
      key: image.key,
      origin: assets.origin,
      root,
    })
    delete image.pending
    await writeManifest()
    console.log(`${result.action}: ${result.url}`)
  }
}

const pending = getPendingImages(manifest).length
console.log(
  `Link previews complete: ${fetched} fetched, ${Object.keys(manifest).length} total, ${pending} image(s) waiting for --upload.`,
)

async function fetchPreview(key) {
  const [site, ...parts] = key.split('/')

  try {
    const { image, video, ...preview } = await sites[site].fetch(...parts)
    const isPerson = site === 'github' || parts[0] === 'space'
    const record = {
      ...preview,
      ...(image && { image: await saveImage(key, image, isPerson ? AVATAR : COVER) }),
      ...(video && {
        video: { ...video, image: await saveImage(`${key}-video`, video.image, COVER) },
      }),
    }
    fetched += 1
    console.log(`fetched: ${key}`)
    return record
  } catch (error) {
    // The others are still worth keeping, and so is what this one showed before.
    process.exitCode = 1
    console.error(`failed: ${key}: ${error.message}`)
    return previous[key]
  } finally {
    await setTimeout(sites[site].pause)
  }
}

function getImages(previews) {
  return Object.values(previews).flatMap(({ image, video }) =>
    [image, video?.image].filter(Boolean),
  )
}

function getPendingImages(previews) {
  return getImages(previews).filter((image) => image.pending)
}

async function readLinkedKeys() {
  const keys = new Set()

  for (const file of await readdir(contentRoot, { recursive: true })) {
    if (!file.endsWith('.md')) continue
    const document = (await readFile(join(contentRoot, file), 'utf8')).replaceAll(CODE_BLOCKS, '')

    for (const [url] of document.matchAll(/https?:\/\/[^\s)"'<>\]]+/g)) {
      const key = getPreviewKey(url)
      if (key && Object.hasOwn(sites, key.split('/')[0])) keys.add(key)
    }
  }

  return [...keys].sort((first, second) => first.localeCompare(second))
}

function fetchBilibili(kind, id) {
  return { opus: fetchOpus, space: fetchSpace, video: fetchVideo }[kind](id)
}

/** A user or organization, a repository, or an issue or pull request in it. */
async function fetchGitHub(owner, name, number) {
  if (!name) {
    const user = await fetchGitHubApi(`users/${owner}`)
    return {
      author: user.name || user.login,
      login: user.login,
      text: user.bio?.trim() ?? '',
      image: user.avatar_url,
    }
  }

  const repository = await fetchGitHubApi(`repos/${owner}/${name}`)
  // gh sees the owner's private ones too, and this goes on a public page.
  if (repository.private) throw new Error('the repository is private')
  if (!number) {
    return {
      title: repository.full_name,
      text: repository.description?.trim() ?? '',
      language: repository.language ?? undefined,
    }
  }

  const issue = await fetchGitHubApi(`repos/${owner}/${name}/issues/${number}`)
  return {
    title: issue.title,
    author: issue.user?.login ?? 'ghost',
    date: issue.created_at,
    issue: `${repository.full_name}#${number}`,
    state: issue.pull_request?.merged_at ? 'merged' : issue.state,
  }
}

async function fetchGitHubApi(path) {
  const { stdout } = await withRetries(() =>
    execFile('gh', ['api', path], { maxBuffer: 10 * 1024 * 1024, timeout: 20_000 }),
  )
  return JSON.parse(stdout)
}

async function fetchYouTube(id) {
  const address = `https://www.youtube.com/watch?v=${id}`
  const video = await (
    await request(`https://www.youtube.com/oembed?format=json&url=${encodeURIComponent(address)}`)
  ).json()
  const html = await (await request(address)).text()
  const date = /"publishDate":"([^"]+)"/.exec(html)?.[1]
  const duration = /"lengthSeconds":"(\d+)"/.exec(html)?.[1]
  if (!date || !duration) throw new Error('the page has no date or length')
  return {
    title: video.title,
    author: video.author_name,
    date: new Date(date).toISOString(),
    duration: Number(duration),
    image: `https://i.ytimg.com/vi/${id}/maxresdefault.jpg`,
  }
}

async function fetchVideo(id) {
  const query = id.startsWith('av') ? `aid=${id.slice(2)}` : `bvid=${id}`
  const data = await fetchApi(`https://api.bilibili.com/x/web-interface/view?${query}`)
  return {
    title: data.title,
    author: data.owner.name,
    date: toIsoDate(data.pubdate),
    duration: data.duration,
    image: data.pic,
  }
}

async function fetchSpace(id) {
  const data = await fetchApi(`https://api.bilibili.com/x/web-interface/card?mid=${id}`)
  return {
    author: data.card.name,
    text: data.card.sign.trim(),
    videos: data.archive_count,
    image: data.card.face,
    video: await fetchSpaceVideo(id),
  }
}

/** The video a user has pinned, else their most played one. */
async function fetchSpaceVideo(id) {
  const pinned = await fetchApi(`https://api.bilibili.com/x/space/top/arc?vmid=${id}`, [
    NOTHING_PINNED,
  ])
  if (pinned) return pickVideo(pinned)

  const { archives } = await fetchApi(
    `https://api.bilibili.com/x/series/recArchivesByKeywords?mid=${id}&keywords=&orderby=views&ps=100&pn=1`,
  )
  const [popular] = (archives ?? []).sort((first, second) => second.stat.view - first.stat.view)
  return popular && pickVideo(popular)
}

function pickVideo({ bvid, pic, title }) {
  return { id: bvid, title, image: pic }
}

// The API for these refuses scripts, but the page carries the same data.
async function fetchOpus(id) {
  const html = await (await request(`https://www.bilibili.com/opus/${id}`)).text()
  const json = /window\.__INITIAL_STATE__=(\{.*?\});\(function/s.exec(html)?.[1]
  if (!json) throw new Error('the page has no data')

  const { modules } = JSON.parse(json).detail
  const author = modules.find((item) => item.module_author).module_author
  const paragraphs = modules.find((item) => item.module_content)?.module_content.paragraphs ?? []
  const text = paragraphs
    .flatMap((paragraph) => paragraph.text?.nodes ?? [])
    .map((node) => node.word?.words ?? node.rich?.text ?? '')
    .join('')
  return {
    author: author.name,
    text: text.replaceAll(/[^\S\n]+\n/g, '\n').trim(),
    date: toIsoDate(Number(author.pub_ts)),
    image: paragraphs.flatMap((paragraph) => paragraph.pic?.pics ?? [])[0]?.url,
  }
}

/** An API's data, or nothing for a code that says there is none. */
async function fetchApi(url, emptyCodes = []) {
  const { code, data, message } = await (await request(url)).json()
  if (emptyCodes.includes(code)) return undefined
  if (code !== 0) throw new Error(`${code} ${message}`)
  return data
}

function request(url) {
  return withRetries(async () => {
    const response = await fetch(url, {
      headers: { 'User-Agent': USER_AGENT },
      signal: AbortSignal.timeout(10_000),
    })
    if (!response.ok) throw new Error(`${response.status} for ${url}`)
    return response
  })
}

async function withRetries(operation) {
  for (let attempt = 1; ; attempt += 1) {
    try {
      return await operation()
    } catch (error) {
      if (attempt === 3) throw error
      await setTimeout(3000 * attempt)
    }
  }
}

/** Keeps a small copy, without the source's metadata, under a key that changes with its contents. */
async function saveImage(key, url, size) {
  const response = await request(url.replace(/^http:/, 'https:'))
  const { data, info } = await sharp(Buffer.from(await response.arrayBuffer()))
    .rotate()
    .resize({ ...size, withoutEnlargement: true })
    .webp({ effort: 6, quality: 80 })
    .toBuffer({ resolveWithObject: true })
  const hash = createHash('sha256').update(data).digest('hex').slice(0, 8)
  const image = {
    key: `link-previews/${key}-${hash}.webp`,
    height: info.height,
    width: info.width,
  }
  const known = getImages(previous).find((item) => item.key === image.key)
  if (known && !known.pending) return image

  const file = join(imagesRoot, image.key)
  await mkdir(dirname(file), { recursive: true })
  await writeFile(file, data)
  return { ...image, pending: true }
}

function toIsoDate(seconds) {
  return new Date(seconds * 1000).toISOString()
}

async function writeManifest() {
  await writeFile(manifestPath, `${JSON.stringify(manifest, null, 2)}\n`)
}
