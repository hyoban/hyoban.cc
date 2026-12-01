import { describe, expect, it } from 'vite-plus/test'

import { cleanMarkdownForAgents, formatEntryMarkdown, formatLlmsTxt } from './post-markdown.ts'

describe('post markdown', () => {
  it('replaces inline svg diagrams and videos with concise text while preserving mermaid and code', () => {
    const source = [
      '<figure class="diagram"><svg viewBox="0 0 10 10" aria-label="三阶段示意图"><rect width="10" height="10"/></svg><figcaption>系统返回手势</figcaption></figure>',
      '',
      '<figure class="video"><video src="https://image.hyoban.cc/demo.mp4" controls></video><figcaption>对比录屏</figcaption></figure>',
      '',
      '```mermaid 流程图',
      'flowchart LR',
      '  A --> B',
      '```',
      '',
      '<details>',
      '<summary>代码：BackGesture</summary>',
      '',
      '```kotlin',
      'val html = "<details><summary>keep</summary></details>"',
      '```',
      '',
      '</details>',
    ].join('\n')

    const cleaned = cleanMarkdownForAgents(source)
    expect(cleaned).not.toContain('<svg')
    expect(cleaned).not.toContain('<video')
    expect(cleaned).toContain('> [图示] 系统返回手势\n> 三阶段示意图')
    expect(cleaned).toContain('> [视频] 对比录屏（https://image.hyoban.cc/demo.mp4）')
    expect(cleaned).toContain('```mermaid 流程图\nflowchart LR\n  A --> B\n```')
    expect(cleaned).toContain('**代码：BackGesture**')
    expect(cleaned).toContain('val html = "<details><summary>keep</summary></details>"')
  })

  it('formats an entry with metadata header', () => {
    const md = formatEntryMarkdown(
      {
        title: '测试文章',
        link: 'test-post',
        description: '简介',
        pubDate: new Date('2026-12-01T13:00:00.000Z'),
        body: '正文内容',
      },
      'https://hyoban.cc/',
    )
    expect(md).toBe(
      '# 测试文章\n\n- URL: https://hyoban.cc/test-post/\n- Published: 2026-12-01\n- Description: 简介\n\n正文内容\n',
    )
  })

  it('formats llms.txt with markdown links for posts', () => {
    const text = formatLlmsTxt({
      title: 'hyoban',
      description: 'desc',
      siteUrl: 'https://hyoban.cc/',
      posts: [
        {
          title: 'Telegram',
          link: 'telegram-back',
          description: 'Compose back gesture',
          pubDate: new Date('2026-12-01T13:00:00.000Z'),
        },
      ],
    })
    expect(text).toContain('# hyoban')
    expect(text).toContain(
      '- [Telegram](https://hyoban.cc/telegram-back.md): Compose back gesture (2026-12-01)',
    )
  })
})
