import { describe, expect, it } from 'vitest'
import { escapeHtml, highlightWith } from './caseHighlight'

// ---------------- escapeHtml ----------------
describe('escapeHtml — v-html 注入路径的最后一道防线', () => {
  it('转义 <script> 标签，阻止浏览器解析执行', () => {
    const out = escapeHtml('<script>alert("xss")</script>')
    // script 标签被转义，浏览器会把整个当作纯文本显示
    expect(out).toBe('&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt;')
    expect(out).not.toContain('<script>')
    expect(out).not.toContain('</script>')
    // 'alert' 作为文本内容仍存在，这是预期的——escapeHtml 只转义 HTML 语法，不过滤关键词
  })

  it('转义事件处理器属性如 onerror=alert(1)', () => {
    const out = escapeHtml('<img src=x onerror=alert(1)>')
    expect(out).toBe('&lt;img src=x onerror=alert(1)&gt;')
  })

  it('转义双引号，防止闭合属性注入', () => {
    const out = escapeHtml('" onmouseover="alert(1)"')
    expect(out).toBe('&quot; onmouseover=&quot;alert(1)&quot;')
  })

  it('转义单引号，防止闭合 JS 字符串', () => {
    const out = escapeHtml("' onfocus='alert(1)")
    expect(out).toBe('&#39; onfocus=&#39;alert(1)')
  })

  it('转义 & 符号，防止实体编码混淆', () => {
    expect(escapeHtml('&amp;')).toBe('&amp;amp;')
  })

  it('空值、null、undefined 安全降级为空字符串（匹配现有实现：text || ""）', () => {
    expect(escapeHtml(undefined)).toBe('')
    expect(escapeHtml(null)).toBe('')
    expect(escapeHtml('')).toBe('')
    // 原实现 String(text || '') 会把所有 falsy 值归为 ''，包括 0 和 false
    expect(escapeHtml(0)).toBe('')
    expect(escapeHtml(false)).toBe('')
  })

  it('纯文本无特殊字符时不做改动', () => {
    expect(escapeHtml('你好世界 hello world')).toBe('你好世界 hello world')
  })
})

// ---------------- highlightWith ----------------
describe('highlightWith — 先转义再高亮的顺序很关键', () => {
  const SAFE_PATTERN = /刷单|返利/g

  it('关键词被正确套上 <mark class="risk-mark"> 标签', () => {
    const out = highlightWith('刷单返利都是诈骗', SAFE_PATTERN)
    expect(out).toContain('<mark class="risk-mark">刷单</mark>')
    expect(out).toContain('<mark class="risk-mark">返利</mark>')
  })

  it('原文中的恶意标签先被 escapeHtml 转义，不可能被注入', () => {
    const out = highlightWith('我刷单<script>alert(1)</script>哦', SAFE_PATTERN)
    // 刷单被高亮，但 <script> 已被转义
    expect(out).toContain('<mark class="risk-mark">刷单</mark>')
    expect(out).not.toContain('<script>')
    expect(out).toContain('&lt;script&gt;')
  })

  it('原文中的恶意标签不会破坏高亮逻辑', () => {
    const out = highlightWith('刷单<script>alert(1)</script>返利', SAFE_PATTERN)
    expect(out).toMatch(/<mark class="risk-mark">刷单<\/mark>/)
    expect(out).toMatch(/&lt;script&gt;alert\(1\)&lt;\/script&gt;/)
    expect(out).toMatch(/<mark class="risk-mark">返利<\/mark>/)
  })

  it('高亮用的 <mark> 标签不会被二次转义（escapeHtml 在 replace 之前执行）', () => {
    const out = highlightWith('刷单', SAFE_PATTERN)
    expect(out).toBe('<mark class="risk-mark">刷单</mark>')
  })

  it('空输入安全返回空字符串', () => {
    expect(highlightWith('', SAFE_PATTERN)).toBe('')
    expect(highlightWith(null, SAFE_PATTERN)).toBe('')
  })

  it('无关键词时返回纯转义后的文本', () => {
    const out = highlightWith('这是普通文本 <b>不是</b> 诈骗', SAFE_PATTERN)
    expect(out).toBe('这是普通文本 &lt;b&gt;不是&lt;/b&gt; 诈骗')
    expect(out).not.toContain('<mark')
  })
})
