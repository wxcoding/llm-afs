import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { describe, expect, it } from 'vitest'
import MessageBubble from './MessageBubble.vue'

const mountMessage = (msg) =>
  mount(MessageBubble, {
    props: { msg },
    global: {
      plugins: [createPinia()],
      stubs: { ElAvatar: true, ElIcon: true, ElTag: true }
    }
  })

describe('MessageBubble', () => {
  it('warns users when an answer has no trusted knowledge-base evidence', () => {
    const wrapper = mountMessage({
      role: 'assistant',
      content: '请谨慎核实。',
      sources: [],
      noEvidence: true,
      degraded: false
    })

    expect(wrapper.text()).toContain('未检索到可信的知识库依据')
    expect(wrapper.text()).toContain('拨打 96110 核实')
  })

  it('does not show the no-evidence warning when citations are available', () => {
    const wrapper = mountMessage({
      role: 'assistant',
      content: '请查看来源。',
      sources: [{ title: '反诈指南', type: 'knowledge', score: 0.9 }],
      noEvidence: false,
      degraded: false
    })

    expect(wrapper.text()).toContain('反诈指南')
    expect(wrapper.text()).not.toContain('未检索到可信的知识库依据')
  })

  it('renders inline citation badges aligned with the source order', () => {
    const wrapper = mountMessage({
      role: 'assistant',
      content: '刷单返利是典型诈骗 [1]，不要轻信陌生链接 [2]。',
      sources: [
        { id: 11, title: '刷单返利', type: 'knowledge', score: 0.9 },
        { id: 12, title: '网络诈骗', type: 'knowledge', score: 0.8 }
      ],
      noEvidence: false,
      degraded: false
    })

    const badges = wrapper.findAll('.cite-badge')
    expect(badges).toHaveLength(2)
    expect(badges[0].attributes('data-cite')).toBe('1')
    expect(badges[1].attributes('data-cite')).toBe('2')
  })

  it('leaves citation markers beyond the available sources untouched', () => {
    const wrapper = mountMessage({
      role: 'assistant',
      content: '参见 [5]。',
      sources: [{ id: 1, title: '反诈指南', type: 'knowledge', score: 0.9 }],
      noEvidence: false,
      degraded: false
    })

    expect(wrapper.findAll('.cite-badge')).toHaveLength(0)
    expect(wrapper.find('.markdown-body').text()).toContain('[5]')
  })

  it('shows copy and regenerate actions for a finished assistant answer', () => {
    const wrapper = mount(MessageBubble, {
      props: {
        msg: {
          role: 'assistant',
          content: '回答内容',
          sources: [],
          noEvidence: false,
          degraded: false
        },
        canRegenerate: true
      },
      global: {
        plugins: [createPinia()],
        stubs: { ElAvatar: true, ElIcon: true, ElTag: true }
      }
    })

    expect(wrapper.text()).toContain('复制')
    expect(wrapper.text()).toContain('重新生成')
  })
})
