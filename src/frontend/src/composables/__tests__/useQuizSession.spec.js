import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useQuizSession } from '../useQuizSession'
import { useKnowledgeBaseStore } from '../../stores/knowledgeBase'

const routeState = vi.hoisted(() => ({ query: {} }))

vi.mock('vue-router', () => ({
  useRoute: () => ({
    name: 'quiz',
    query: routeState.query,
    get fullPath() {
      return `/quiz?${JSON.stringify(routeState.query)}`
    },
  }),
}))

vi.mock('../../api/quiz', () => ({
  answerQuestion: vi.fn(),
  deleteQuestion: vi.fn(),
  generateQuestions: vi.fn(),
  getFacets: vi.fn(),
  getGenerationJob: vi.fn(),
  getHistory: vi.fn(),
  getOverview: vi.fn(),
  getPractice: vi.fn(),
  getRunningJob: vi.fn(),
  getWrongQuestions: vi.fn(),
  listWeakPoints: vi.fn(),
}))

import {
  answerQuestion,
  deleteQuestion,
  getFacets,
  getHistory,
  getOverview,
  getPractice,
  getRunningJob,
  getWrongQuestions,
  listWeakPoints,
} from '../../api/quiz'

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
  routeState.query = {}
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
  getFacets.mockResolvedValue({
    subjects: [
      {
        name: '数据结构',
        count: 2,
        chapters: [{ name: '线性表', count: 2, tags: [{ name: '顺序表', count: 2 }] }],
      },
    ],
  })
  getWrongQuestions.mockResolvedValue({ total: 0, items: [] })
  getHistory.mockResolvedValue({
    total: 0,
    page: 1,
    size: 20,
    correctCount: 0,
    accuracy: 0,
    avgDurationMs: 0,
    items: [],
  })
  answerQuestion.mockResolvedValue({ correct: true, correctOption: 'A', explanation: '', sourceQuote: '' })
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

  it('筛选后练习请求带上科目/章节/考点参数', async () => {
    wrapper = mount(Harness)
    await flushPromises()

    session.filters.value.subject = '数据结构'
    session.filters.value.chapter = '线性表'
    session.filters.value.tag = '顺序表'
    await session.applyFilters()

    expect(getPractice).toHaveBeenLastCalledWith(5, 10, [], {
      subject: '数据结构',
      chapter: '线性表',
      tag: '顺序表',
    })
    expect(getWrongQuestions).toHaveBeenLastCalledWith(
      5,
      { subject: '数据结构', chapter: '线性表', tag: '顺序表' },
      50,
      0,
    )
    expect(getHistory).toHaveBeenLastCalledWith(
      5,
      { subject: '数据结构', chapter: '线性表', tag: '顺序表' },
      1,
      20,
    )
  })

  it('切到错题重练时只传 mode=wrong，答对后刷新错题本与历史', async () => {
    wrapper = mount(Harness)
    await flushPromises()

    await session.setMode('wrong')

    expect(getPractice).toHaveBeenLastCalledWith(5, 10, [], { mode: 'wrong' })
    expect(session.isWrongMode.value).toBe(true)

    await session.choose({ questionId: 1 }, 'B')

    expect(answerQuestion).toHaveBeenCalledWith(1, 'B', expect.any(Number))
    expect(getWrongQuestions.mock.calls.length).toBeGreaterThan(1)
  })

  it('清除筛选后回到不带筛选的调用', async () => {
    wrapper = mount(Harness)
    await flushPromises()
    session.filters.value.subject = '数据结构'
    await session.applyFilters()

    await session.resetFilters()

    expect(session.filters.value).toEqual({ subject: '', chapter: '', tag: '' })
    expect(getPractice).toHaveBeenLastCalledWith(5, 10, [])
  })

  it('从学习闭环带考点参数跳转时，进入即按考点拉题', async () => {
    routeState.query = { kbId: '5', subject: '计算机网络', tag: 'CSMA/CD' }
    wrapper = mount(Harness)
    await flushPromises()

    expect(session.filters.value).toEqual({
      subject: '计算机网络',
      chapter: '',
      tag: 'CSMA/CD',
    })
    expect(getPractice).toHaveBeenCalledWith(5, 10, [], {
      subject: '计算机网络',
      tag: 'CSMA/CD',
    })
  })

  it('作答响应里的专项任务进度写入答案结果', async () => {
    answerQuestion.mockResolvedValueOnce({
      correct: true,
      correctOption: 'A',
      explanation: '',
      sourceQuote: '',
      mastery: 1,
      mastered: false,
      taskProgress: {
        taskId: 7,
        title: '巩固「CSMA/CD」· 数据链路层',
        completedCount: 3,
        targetCount: 3,
        completed: true,
        feedback: '完成 3 道「CSMA/CD」练习，答对 3 道，正确率 100%；掌握度 0→1',
      },
    })
    wrapper = mount(Harness)
    await flushPromises()

    await session.choose({ questionId: 1 }, 'A')

    const result = session.answers.value[1].result
    expect(result.taskProgress.completed).toBe(true)
    expect(result.taskProgress.completedCount).toBe(3)
    expect(result.taskProgress.feedback).toContain('掌握度 0→1')
  })
})
