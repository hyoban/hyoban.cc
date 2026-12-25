import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { afterEach, beforeEach, expect, test, vi } from 'vite-plus/test'

import { remarkMomentEmbeds } from './moment-embeds.ts'
import type { MdNode } from './record-embed.ts'

const fixtures = fileURLToPath(
  new URL('../../../packages/data-spec/test/fixtures/data', import.meta.url),
)
const BUND = 'entries/2025/05/01JT5BEW80MM072R5KF2QG2X8J.json'
const bundLink = '/m/01jt5bew80mm072r5kf2qg2x8j/'

let root: string
let warn: ReturnType<typeof vi.spyOn>

beforeEach(() => {
  root = mkdtempSync(join(tmpdir(), 'moment-embeds-'))
  cpSync(fixtures, root, { recursive: true })
  warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
})

afterEach(() => {
  warn.mockRestore()
  rmSync(root, { recursive: true })
})

function edit(file: string, change: (json: any) => void) {
  const path = join(root, file)
  const json = JSON.parse(readFileSync(path, 'utf8'))
  change(json)
  writeFileSync(path, JSON.stringify(json))
}

const link = (url: string): MdNode => ({
  type: 'link',
  url,
  children: [{ type: 'text', value: '外滩' }],
})

function embed(...children: MdNode[]) {
  const tree: MdNode = { type: 'root', children: [{ type: 'paragraph', children }] }
  remarkMomentEmbeds({ root })(tree)
  return tree.children![0]!
}

test('a link alone in its paragraph becomes the card', () => {
  const node = embed(link(bundLink))

  expect(node.type).toBe('html')
  expect(node.value).toContain('<blockquote><p>到外滩了，人比想象的多。</p></blockquote>')
  expect(node.value).toContain('style="--ratio: 1.3333"')
  expect(node.value).toContain('alt="外滩江边一排老楼"')
  expect(node.value).toMatch(
    /<figcaption><a href="\/m\/01jt5bew80mm072r5kf2qg2x8j\/">2025 年 5 月 1 日 15:20 [^<]+<\/a>/,
  )
  expect(warn).not.toHaveBeenCalled()
})

test('the address may carry the site, as sharing copies it', () => {
  expect(embed(link(`https://hyoban.cc${bundLink}`)).type).toBe('html')
  expect(embed(link(`https://example.com${bundLink}`)).type).toBe('paragraph')
})

test('a link in a sentence stays a link', () => {
  const node = embed({ type: 'text', value: '去了' }, link(bundLink))

  expect(node.type).toBe('paragraph')
  expect(node.children?.[1]).toEqual(link(bundLink))
})

test('words are escaped and keep their lines', () => {
  edit(BUND, (entry) => (entry.parts.text.text = '<b>一</b>\n二\n\n三'))

  expect(embed(link(bundLink)).value).toContain('<p>&lt;b&gt;一&lt;/b&gt;<br>二</p><p>三</p>')
})

test('three photos show, the last counting the rest, and a video shows its poster', () => {
  edit(BUND, ({ parts }) => {
    const [photo] = parts.media.items
    const { variants: _, ...poster } = photo.published
    const video = {
      ...photo,
      type: 'video',
      published: {
        key: poster.key.replace('.jpg', '.mp4'),
        contentType: 'video/mp4',
        bytes: 1,
        etag: poster.etag,
        poster: { ...poster, variants: [] },
      },
    }
    parts.media.items = [video, photo, photo, photo, photo].map((item, index) => ({
      ...item,
      uid: photo.uid.slice(0, -1) + index,
    }))
  })
  const { value } = embed(link(bundLink))

  expect(value!.match(/<img /g)).toHaveLength(3)
  expect(value!.match(/moment-embed__play/g)).toHaveLength(1)
  expect(value).toContain('+2</span>')
  expect(value).not.toContain('.mp4')
})

test.each([
  ['private', () => '/m/01hrhn2530zjec38ybfdyknbh1/'],
  ['unknown', () => '/m/01jt5bew80mm072r5kf2qg2x8z/'],
  [
    'planned',
    () => {
      edit(BUND, (entry) => (entry.planned = true))
      return bundLink
    },
  ],
  [
    "in a planned trip's time",
    () => {
      edit('collections/2025-shanghai.json', (trip) => (trip.planned = true))
      return bundLink
    },
  ],
])('one that is %s leaves the words of its link and warns', (_, prepare) => {
  expect(embed(link(prepare()))).toEqual({
    type: 'paragraph',
    children: [{ type: 'text', value: '外滩' }],
  })
  expect(warn).toHaveBeenCalledOnce()
})
