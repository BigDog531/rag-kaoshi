import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ChatMessageBubble from '../ChatMessageBubble.vue'

function makeMessage(overrides = {}) {
  return {
    messageId: 1,
    role: 'assistant',
    content: '进程是资源分配的单位[1]，线程是调度的单位[2]。',
    citations: [
      { chunkId: 'c1', index: 1, fileName: '操作系统.pdf', score: 0.91, text: '进程是资源分配的基本单位……' },
      { chunkId: 'c2', index: 2, fileName: '操作系统.pdf', score: 0.88, text: '线程是 CPU 调度的基本单位……' },
    ],
    grounded: true,
    streaming: false,
    stopped: false,
    showCitations: false,
    cached: false,
    error: '',
    ...overrides,
  }
}

describe('ChatMessageBubble', () => {
  it('把正文里的 [n] 拆成可点击引用，其余文本保持原样', () => {
    const wrapper = mount(ChatMessageBubble, {
      props: { msg: makeMessage(), index: 1 },
    })

    const refs = wrapper.findAll('.cite-ref')
    expect(refs).toHaveLength(2)
    expect(refs[0].text()).toBe('[1]')
    expect(refs[1].text()).toBe('[2]')
    expect(wrapper.find('.bubble-text').text()).toContain('进程是资源分配的单位')
    expect(wrapper.find('.bubble-text').text()).toContain('线程是调度的单位')
  })

  it('批注高亮同步到气泡内对应引用，仅当前消息或批注来源消息生效', () => {
    const msg = makeMessage()

    const current = mount(ChatMessageBubble, {
      props: { msg, index: 1, noteIndex: 2, activeCitationIndex: 1, noteSource: false },
    })
    expect(current.findAll('.cite-ref')[0].classes()).not.toContain('active')
    expect(current.findAll('.cite-ref')[1].classes()).toContain('active')

    const marginSource = mount(ChatMessageBubble, {
      props: { msg, index: 0, noteIndex: 2, activeCitationIndex: 1, noteSource: true },
    })
    expect(marginSource.findAll('.cite-ref')[1].classes()).toContain('active')

    const unrelated = mount(ChatMessageBubble, {
      props: { msg, index: 0, noteIndex: 2, activeCitationIndex: 1, noteSource: false },
    })
    expect(unrelated.findAll('.cite-ref')[1].classes()).not.toContain('active')
  })

  it('点击引用标记抛出 focus-citation，点击引用按钮抛出 toggle-citations', async () => {
    const msg = makeMessage()
    const wrapper = mount(ChatMessageBubble, { props: { msg, index: 2 } })

    await wrapper.findAll('.cite-ref')[1].trigger('click')
    expect(wrapper.emitted('focus-citation')).toEqual([[2, 2]])

    await wrapper.find('.cite-toggle').trigger('click')
    expect(wrapper.emitted('toggle-citations')).toEqual([[msg]])
    expect(wrapper.find('.cite-toggle').text()).toBe('引用（2）')
  })

  it('展开引用列表时渲染出处，流式输出时显示光标', () => {
    const wrapper = mount(ChatMessageBubble, {
      props: { msg: makeMessage({ showCitations: true, streaming: true }), index: 0 },
    })

    const items = wrapper.findAll('.citation-list li')
    expect(items).toHaveLength(2)
    expect(items[0].text()).toContain('操作系统.pdf')
    expect(items[0].text()).toContain('相似度 0.91')
    expect(wrapper.find('.caret').exists()).toBe(true)
    expect(wrapper.find('.cite-toggle').text()).toBe('收起引用')
  })
})