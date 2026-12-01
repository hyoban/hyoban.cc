import { describe, expect, it } from 'vite-plus/test'

import { mermaidFigure, remarkMermaid } from './mermaid-diagrams.ts'

describe('mermaid diagrams', () => {
  it('draws a diagram as a figure captioned by the fence', () => {
    const html = mermaidFigure('flowchart LR\n  A[开始] --> B[结束]', '<流程>', 1)
    expect(html).toMatch(/^<figure class="diagram"><svg role="img" aria-label="&lt;流程&gt;"/)
    expect(html).toContain('<figcaption>&lt;流程&gt;</figcaption>')
  })

  it('leaves out the caption when the fence has none', () => {
    const html = mermaidFigure('flowchart LR\n  A --> B', null, 2)
    expect(html).toContain('role="img" aria-label="示意图"')
    expect(html).not.toContain('<figcaption>')
  })

  it('replaces only mermaid blocks', () => {
    const tree = {
      type: 'root',
      children: [
        { type: 'code', lang: 'mermaid', value: 'flowchart LR\n  A --> B' },
        { type: 'code', lang: 'ts', value: 'const a = 1' },
        { type: 'code', lang: 'mermaid', value: 'flowchart LR\n  C --> D' },
      ],
    }
    remarkMermaid()(tree)
    expect(tree.children.map((node) => node.type)).toEqual(['html', 'code', 'html'])
    expect(tree.children[0]?.value).toContain('<svg')
    expect(tree.children[1]?.value).toBe('const a = 1')
  })
})
