import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ExamPointView from '../ExamPointView.vue'
import { useKnowledgeBaseStore } from '../../stores/knowledgeBase'

vi.mock('../../api/examPoints', () => ({
  listExamPoints: vi.fn(),
  importExamPoints: vi.fn(),
  deleteExamPoint: vi.fn(),
  deleteAllExamPoints: vi.fn(),
}))

import { deleteExamPoint, listExamPoints } from '../../api/examPoints'

const POINTS = [
  {
    id: 1,
    chapterPath: '第2章 进程管理 > 2.3 线程',
    pointName: '线程切换',
    importance: 'KEY',
    importanceLabel: '重点',
    questionTypes: ['SINGLE_CHOICE', 'CALCULATION'],
  },
  {
    id: 2,
    chapterPath: '第2章 进程管理 > 2.3 线程',
    pointName: '线程的栈',
    importance: 'MASTER',
    importanceLabel: '掌握',
    questionTypes: ['SINGLE_CHOICE'],
  },
  {
    id: 3,
    chapterPath: '第2章 进程管理 > 2.1 进程',
    pointName: '进程的状态',
    importance: 'KNOW',
    importanceLabel: '了解',
    questionTypes: ['SINGLE_CHOICE'],
  },
]

let wrapper

beforeEach(() => {
  const store = useKnowledgeBaseStore()
  store.knowledgeBases.value = [{ id: 5, name: '四大件' }]
  store.selectedKbId.value = '5'
  store.loaded.value = true
  store.loading.value = false
  listExamPoints.mockResolvedValue(POINTS)
  deleteExamPoint.mockResolvedValue()
})

afterEach(() => {
  wrapper?.unmount()
  wrapper = null
  vi.clearAllMocks()
  window.confirm = () => true
})

describe('考点页', () => {
  it('按重要度渲染统计与题型中文标签', async () => {
    wrapper = mount(ExamPointView)
    await flush()

    const stats = wrapper.findAll('.usage-stat-value').map((node) => node.text())
    expect(stats).toEqual(['1', '1', '1'])
    expect(wrapper.findAll('tbody tr')).toHaveLength(3)
    expect(wrapper.text()).toContain('单选 / 计算')
    expect(wrapper.text()).toContain('重点')
  })

  it('删除单条后从列表移除', async () => {
    window.confirm = () => true
    wrapper = mount(ExamPointView)
    await flush()

    await wrapper.findAll('tbody tr')[0].find('button').trigger('click')
    await flush()

    expect(deleteExamPoint).toHaveBeenCalledWith(1)
    expect(wrapper.findAll('tbody tr')).toHaveLength(2)
  })
})

async function flush() {
  await Promise.resolve()
  await Promise.resolve()
  await wrapper.vm.$nextTick()
}
