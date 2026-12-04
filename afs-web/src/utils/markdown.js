import MarkdownIt from 'markdown-it'

// 模块级单例：整个应用只创建一次 MarkdownIt 实例和插件注册
// 之前在 MessageBubble.vue 的 <script setup> 顶层每个组件实例都会 new 一遍，
// 长会话 50 条消息 = 50 个解析器实例，纯内存/CPU 浪费。

const md = new MarkdownIt({ html: false, linkify: true, breaks: true })

// 默认链接统一新窗口打开，并加 rel 防 window.opener 泄漏
const defaultLinkOpen = md.renderer.rules.link_open
md.renderer.rules.link_open = (tokens, idx, options, env, self) => {
  tokens[idx].attrSet('target', '_blank')
  tokens[idx].attrSet('rel', 'noopener noreferrer')
  return defaultLinkOpen
    ? defaultLinkOpen(tokens, idx, options, env, self)
    : self.renderToken(tokens, idx, options)
}

/**
 * 根据 blockquote 内部文本关键词自动着色：
 * - 警告类（含 ⚠️、警告、96110、立即、危险）→ 红色警告卡
 * - 提示类（含 💡、提示、建议、方法、技巧）→ 绿色提示卡
 * - 其他 → 默认蓝色提示卡
 */
export const blockquoteClassify = (text) => {
  if (/⚠️|警告|96110|立即|危险|禁止|不要|切勿/.test(text)) return 'blockquote-warn'
  if (/💡|提示|建议|方法|技巧|如何/.test(text)) return 'blockquote-tip'
  return 'blockquote-info'
}

// 在 markdown-it core 阶段给 blockquote token 注入语义 class
md.core.ruler.after('inline', 'blockquote-classify', (state) => {
  const tokens = state.tokens
  for (let i = 0; i < tokens.length; i++) {
    if (tokens[i].type !== 'blockquote_open') continue
    let inner = ''
    let depth = 1
    let j = i + 1
    while (j < tokens.length && depth > 0) {
      const tj = tokens[j]
      if (tj.type === 'blockquote_open') depth++
      else if (tj.type === 'blockquote_close') depth--
      else if (tj.content) inner += tj.content
      j++
    }
    tokens[i].attrSet('class', blockquoteClassify(inner))
  }
})

export default md
