import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useQuizSession } from '../useQuizSession'
import { useKnowledgeBaseStore } from '../../stores/knowledgeBase'

vi.mock('../../api/quiz', () => ({
  answerQuestion: vi.fn(),
  deleteQuestion: vi.fn(),
  generateQuestions: vi.fn(),
  getGenerationJob: vi.fn(),
  getOverview: vi.fn(),
  getPractice: vi.fn(),
  getRunningJob: vi.fn(),
  listWeakPoints: vi.fn(),
}))

import { deleteQuestion, getOverview, getPractice, getRunningJob, listWeakPoints } from '../../api/quiz'

let wrapper
let session

const Harness = defineComponent({
  setup() {
    session = useQuizSession()
    return () => h('div')
  },
})

function practiceOf(...ids) {
  return { dueCount: 0, items: ids.map((questionId) => ({ questionId })) }
}

beforeEach(() => {
  localStorage.clear()
  localStorage.setItem('kaoyan-rag-quiz-scope', '5')
  const store = useKnowledgeBaseStore()
  store.knowledgeBases.value = [{ id: 5, name: '四大件' }]
  store.selectedKbId.value = '5'
  store.loaded.value = true
  store.loading.value = false

  getOverview.mockResolvedValue({
    dueCount: 0,
    unmasteredCount: 0,
    masteredCount: 0,
    unansweredCount: 2,
    totalQuestions: 2,
  })
  listWeakPoints.mockResolvedValue([])
  getPractice.mockResolvedValue(practiceOf(1, 2))
  getRunningJob.mockResolvedValue(null)
})

afterEach(() => {
  wrapper?.unmount()
  wrapper = null
  session = null
  vi.clearAllMocks()
})

describe('useQuizSession', () => {
  it('换一组把当前题目 ID 传给后端，并替换为新题', async () => {
    getPractice.mockResolvedValueOnce(practiceOf(1, 2)).mockResolvedValueOnce(practiceOf(3, 4))
    wrapper = mount(Harness)
    await flushPromises()

    await session.refreshPractice()

    expect(getPractice).toHaveBeenLastCalledWith(5, 10, [1, 2])
    expect(session.practice.value.items.map((item) => item.questionId)).toEqual([3, 4])
  })

  it('顶部刷新在未作答时也会换一组新题', async () => {
    getPractice.mockResolvedValueOnce(practiceOf(1, 2)).mockResolvedValueOnce(practiceOf(5, 6))
    wrapper = mount(Harness)
    await flushPromises()

    await session.refreshPage()

    expect(getPractice).toHaveBeenLastCalledWith(5, 10, [1, 2])
    expect(session.practice.value.items.map((item) => item.questionId)).toEqual([5, 6])
  })

  it('已有作答时顶部刷新只更新统计，不覆盖当前题目', async () => {
    wrapper = mount(Harness)
    await flushPromises()
    session.answers.value = { 1: { result: { correctOption: 'A' } } }

    await session.refreshPage()

    expect(getPractice).toHaveBeenCalledTimes(1)
    expect(session.practice.value.items.map((item) => item.questionId)).toEqual([1, 2])
    expect(session.notice.value).toContain('未更换题目')
  })

  it('答案提交中不换题，避免回包写入幽灵答案', async () => {
    wrapper = mount(Harness)
    await flushPromises()
    session.answers.value = { 1: { submitting: true } }

    await session.refreshPractice()
    await session.refreshPage()

    expect(getPractice).toHaveBeenCalledTimes(1)
    expect(session.notice.value).toContain('提交中')
  })

  it('没有更多新题时回填当前题并给出提示', async () => {
    getPractice.mockResolvedValueOnce(practiceOf(1, 2)).mockResolvedValueOnce(practiceOf(1, 2))
    wrapper = mount(Harness)
    await flushPromises()

    await session.refreshPractice()

    expect(session.practice.value.items.map((item) => item.questionId)).toEqual([1, 2])
    expect(session.notice.value).toContain('没有更多新题')
  })

  it('删除单题后从练习列表移除并刷新统计', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true)
    deleteQuestion.mockResolvedValue()
    wrapper = mount(Harness)
    await flushPromises()
    const overviewCalls = getOverview.mock.calls.length

    await session.removeQuestion({ questionId: 1, sourceDeleted: true })

    expect(deleteQuestion).toHaveBeenCalledWith(1)
    expect(session.practice.value.items.map((item) => item.questionId)).toEqual([2])
    expect(session.notice.value).toContain('已删除')
    expect(getOverview.mock.calls.length).toBeGreaterThan(overviewCalls)
    confirmSpy.mockRestore()
  })

  it('取消确认时不删除题目', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false)
    wrapper = mount(Harness)
    await flushPromises()

    await session.removeQuestion({ questionId: 1 })

    expect(deleteQuestion).not.toHaveBeenCalled()
    expect(session.practice.value.items.map((item) => item.questionId)).toEqual([1, 2])
    confirmSpy.mockRestore()
  })
})
