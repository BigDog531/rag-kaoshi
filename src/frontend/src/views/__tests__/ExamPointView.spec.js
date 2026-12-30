import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ExamPointView from '../ExamPointView.vue'
import { useKnowledgeBaseStore } from '../../stores/knowledgeBase'

vi.mock('../../api/examPoints', () => ({
  listExamPoints: vi.fn(),
  importExamPoints: vi.fn(),
  deleteExamPoint: vi.fn(),
  deleteAllExamPoints: vi.fn(),
  createExamPoint: vi.fn(),
  updateExamPoint: vi.fn(),
}))

import { createExamPoint, deleteExamPoint, listExamPoints, updateExamPoint } from '../../api/examPoints'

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
  createExamPoint.mockResolvedValue({ id: 9, ...POINTS[0], pointName: '新建考点' })
  updateExamPoint.mockResolvedValue(POINTS[0])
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

    const deleteButton = wrapper
      .findAll('tbody tr')[0]
      .findAll('button')
      .find((button) => button.text() === '删除')
    await deleteButton.trigger('click')
    await flush()

    expect(deleteExamPoint).toHaveBeenCalledWith(1)
    expect(wrapper.findAll('tbody tr')).toHaveLength(2)
  })

  it('新增单条考点后重新加载列表', async () => {
    wrapper = mount(ExamPointView)
    await flush()

    await wrapper.find('#point-chapter').setValue('第2章 进程管理 > 2.3 线程')
    await wrapper.find('#point-name').setValue('新建考点')
    await wrapper.find('.exam-actions .primary-button').trigger('click')
    await flush()

    expect(createExamPoint).toHaveBeenCalledWith({
      knowledgeBaseId: 5,
      chapterPath: '第2章 进程管理 > 2.3 线程',
      pointName: '新建考点',
      importance: 'KEY',
      questionTypes: ['SINGLE_CHOICE'],
    })
    expect(listExamPoints.mock.calls.length).toBeGreaterThan(1)
  })

  it('编辑单条考点时调用更新接口', async () => {
    wrapper = mount(ExamPointView)
    await flush()

    const editButton = wrapper
      .findAll('tbody tr')[1]
      .findAll('button')
      .find((button) => button.text() === '编辑')
    await editButton.trigger('click')
    expect(wrapper.find('#point-name').element.value).toBe('线程的栈')

    await wrapper.find('#point-name').setValue('线程的栈（改）')
    await wrapper.find('.exam-actions .primary-button').trigger('click')
    await flush()

    expect(updateExamPoint).toHaveBeenCalledWith(2, {
      knowledgeBaseId: 5,
      chapterPath: '第2章 进程管理 > 2.3 线程',
      pointName: '线程的栈（改）',
      importance: 'MASTER',
      questionTypes: ['SINGLE_CHOICE'],
    })
  })
})

async function flush() {
  await Promise.resolve()
  await Promise.resolve()
  await wrapper.vm.$nextTick()
}
