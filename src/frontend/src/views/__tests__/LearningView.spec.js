import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import LearningView from '../LearningView.vue'
import { useKnowledgeBaseStore } from '../../stores/knowledgeBase'

vi.mock('../../api/learning', () => ({
  completeReviewTask: vi.fn(),
  generateReviewTasks: vi.fn(),
  getLearningOverview: vi.fn(),
  getLearningRecords: vi.fn(),
  getWeakChapters: vi.fn(),
  listReviewTasks: vi.fn(),
}))

import {
  completeReviewTask,
  generateReviewTasks,
  getLearningOverview,
  getLearningRecords,
  getWeakChapters,
  listReviewTasks,
} from '../../api/learning'

const OVERVIEW = {
  records: { quiz: 2, analysis: 1, chat: 1, total: 4 },
  weekly: {
    quizAnswers: 2,
    quizCorrect: 1,
    accuracy: 0.5,
    prevQuizAnswers: 1,
    prevQuizCorrect: 1,
    prevAccuracy: 1,
    accuracyDelta: -0.5,
    chatQuestions: 1,
    analysisRecords: 1,
  },
  weakChapterCount: 1,
  weakTagCount: 2,
  dueCount: 1,
  weakChapters: [],
  openTaskCount: 1,
  doneTaskCount: 1,
  doneThisWeek: 1,
  latestCompletedTask: {
    id: 9,
    title: '回看「差错控制」· 数据链路层',
    feedback: '已回看「差错控制」相关资料；掌握度 0→0',
    completedAt: '2026-12-28T10:00:00Z',
  },
  nextAction: { code: 'DO_TASK', label: '有 1 个进行中的复习任务，先完成它们' },
}

const WEAK_CHAPTERS = [
  {
    knowledgeBaseId: 5,
    knowledgeBaseName: '四大件',
    subject: '计算机网络',
    chapter: '数据链路层',
    answered: 2,
    correct: 0,
    wrong: 2,
    accuracy: 0,
    tagCount: 2,
    unmasteredCount: 2,
    dueCount: 1,
    masteredCount: 0,
    weakScore: 100,
    level: 'WEAK',
    keyPointCount: 1,
    weakTags: [{ tag: 'CSMA/CD', mastery: 0, correctCount: 0, wrongCount: 2, nextReviewAt: null }],
  },
]

const TASKS = {
  openCount: 2,
  doneCount: 1,
  items: [
    {
      id: 1,
      knowledgeBaseId: 5,
      knowledgeBaseName: '四大件',
      taskType: 'PRACTICE',
      subject: '计算机网络',
      chapter: '数据链路层',
      tag: 'CSMA/CD',
      chapterPath: '408-计算机网络-数据链路层 > 5. 介质访问控制',
      title: '巩固「CSMA/CD」· 数据链路层',
      reason: '掌握度 0/5，答错 2 次',
      targetCount: 3,
      completedCount: 1,
      correctCount: 1,
      accuracy: 1,
      status: 'OPEN',
      masteryBefore: 0,
      masteryAfter: null,
      feedback: null,
      createdAt: '2026-12-28T09:00:00Z',
      updatedAt: '2026-12-28T09:10:00Z',
      completedAt: null,
    },
    {
      id: 2,
      knowledgeBaseId: 5,
      knowledgeBaseName: '四大件',
      taskType: 'REVIEW',
      subject: '计算机网络',
      chapter: '数据链路层',
      tag: '差错控制',
      chapterPath: '408-计算机网络-数据链路层 > 3. 差错控制',
      title: '回看「差错控制」· 数据链路层',
      reason: '掌握度 0/5，暂无对应题目，回看资料或去问答后手动标记完成',
      targetCount: 1,
      completedCount: 0,
      correctCount: 0,
      accuracy: 0,
      status: 'OPEN',
      masteryBefore: 0,
      masteryAfter: null,
      feedback: null,
      createdAt: '2026-12-28T09:00:00Z',
      updatedAt: '2026-12-28T09:00:00Z',
      completedAt: null,
    },
    {
      id: 3,
      knowledgeBaseId: 5,
      knowledgeBaseName: '四大件',
      taskType: 'PRACTICE',
      subject: '计算机网络',
      chapter: '数据链路层',
      tag: '组帧',
      chapterPath: '408-计算机网络-数据链路层 > 1. 组帧',
      title: '巩固「组帧」· 数据链路层',
      reason: '掌握度 3/5，答错 1 次',
      targetCount: 3,
      completedCount: 3,
      correctCount: 3,
      accuracy: 1,
      status: 'DONE',
      masteryBefore: 3,
      masteryAfter: 4,
      feedback: '完成 3 道「组帧」练习，答对 3 道，正确率 100%；掌握度 3→4',
      createdAt: '2026-12-27T09:00:00Z',
      updatedAt: '2026-12-27T09:30:00Z',
      completedAt: '2026-12-27T09:30:00Z',
    },
  ],
}

const RECORDS = {
  total: 25,
  limit: 20,
  offset: 0,
  counts: { quiz: 2, analysis: 1, chat: 1, total: 4 },
  items: [
    {
      type: 'QUIZ',
      refId: 11,
      knowledgeBaseId: 5,
      knowledgeBaseName: '四大件',
      title: 'CSMA/CD 题一',
      subject: '计算机网络',
      chapter: '数据链路层',
      tag: 'CSMA/CD',
      correct: false,
      verdict: '答错',
      occurredAt: '2026-12-28T09:00:00Z',
    },
    {
      type: 'CHAT',
      refId: 12,
      knowledgeBaseId: 5,
      knowledgeBaseName: '四大件',
      title: 'CSMA/CD 是什么？',
      subject: null,
      chapter: null,
      tag: null,
      correct: null,
      verdict: null,
      occurredAt: '2026-12-28T08:00:00Z',
    },
  ],
}

let wrapper

async function flush() {
  await flushPromises()
  await flushPromises()
}

beforeEach(() => {
  localStorage.clear()
  const store = useKnowledgeBaseStore()
  store.knowledgeBases.value = [{ id: 5, name: '四大件' }]
  store.selectedKbId.value = '5'
  store.loaded.value = true
  store.loading.value = false

  getLearningOverview.mockResolvedValue(OVERVIEW)
  getWeakChapters.mockResolvedValue(WEAK_CHAPTERS)
  listReviewTasks.mockResolvedValue(TASKS)
  getLearningRecords.mockResolvedValue(RECORDS)
  generateReviewTasks.mockResolvedValue({
    created: 1,
    skipped: 0,
    message: '已生成 1 个针对性复习任务',
    tasks: [],
  })
  completeReviewTask.mockResolvedValue({
    ...TASKS.items[1],
    status: 'DONE',
    completedCount: 1,
    feedback: '已回看「差错控制」相关资料；掌握度 0→0，仍薄弱，可生成新一轮任务',
    completedAt: '2026-12-28T11:00:00Z',
  })
})

afterEach(() => {
  wrapper?.unmount()
  wrapper = null
  vi.clearAllMocks()
})

describe('学习闭环页', () => {
  it('渲染闭环总览、薄弱章节、任务与统一学习记录', async () => {
    wrapper = mount(LearningView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a class="router-link"><slot /></a>' } } },
    })
    await flush()

    const text = wrapper.text()
    expect(text).toContain('学习闭环')
    expect(text).toContain('有 1 个进行中的复习任务，先完成它们')
    expect(text).toContain('近 7 天反馈')
    expect(text).toContain('较前一周 -50%')
    expect(text).toContain('数据链路层')
    expect(text).toContain('100 分')
    expect(text).toContain('巩固「CSMA/CD」· 数据链路层')
    expect(text).toContain('回看「差错控制」· 数据链路层')
    expect(text).toContain('掌握度 3 → 4')
    expect(text).toContain('完成 3 道「组帧」练习')
    expect(text).toContain('CSMA/CD 题一')
    expect(text).toContain('已回看「差错控制」相关资料')
    expect(getLearningOverview).toHaveBeenCalledWith(5)
    expect(getLearningRecords).toHaveBeenCalledWith(5, 'ALL', 20, 0)
  })

  it('总览已带完整薄弱章节时直接复用，不再重复请求 /weak-chapters', async () => {
    getLearningOverview.mockResolvedValue({ ...OVERVIEW, allWeakChapters: WEAK_CHAPTERS })
    wrapper = mount(LearningView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a class="router-link"><slot /></a>' } } },
    })
    await flush()

    expect(getWeakChapters).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('数据链路层')
    expect(wrapper.text()).toContain('100 分')
  })

  it('按章节生成复习任务后刷新总览与任务列表', async () => {
    wrapper = mount(LearningView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a class="router-link"><slot /></a>' } } },
    })
    await flush()
    getLearningOverview.mockClear()
    listReviewTasks.mockClear()

    const chapterButton = wrapper
      .findAll('button')
      .find((button) => button.text() === '生成该章节任务')
    expect(chapterButton).toBeTruthy()
    await chapterButton.trigger('click')
    await flush()

    expect(generateReviewTasks).toHaveBeenCalledWith({
      knowledgeBaseId: 5,
      chapter: '数据链路层',
      count: 3,
    })
    expect(wrapper.text()).toContain('已生成 1 个针对性复习任务')
    expect(getLearningOverview).toHaveBeenCalled()
    expect(listReviewTasks).toHaveBeenCalled()
  })

  it('回看任务可手动标记完成并显示反馈', async () => {
    wrapper = mount(LearningView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a class="router-link"><slot /></a>' } } },
    })
    await flush()

    const completeButton = wrapper
      .findAll('button')
      .find((button) => button.text() === '标记已回看')
    expect(completeButton).toBeTruthy()
    await completeButton.trigger('click')
    await flush()

    expect(completeReviewTask).toHaveBeenCalledWith(2)
    expect(wrapper.text()).toContain('已回看「差错控制」相关资料；掌握度 0→0，仍薄弱')
  })

  it('切换记录类型与加载更多按类型分页请求', async () => {
    wrapper = mount(LearningView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a class="router-link"><slot /></a>' } } },
    })
    await flush()

    const quizItems = Array.from({ length: 20 }, (_, index) => ({
      ...RECORDS.items[0],
      refId: 100 + index,
      title: `刷题记录 ${index + 1}`,
    }))
    getLearningRecords.mockResolvedValueOnce({ ...RECORDS, items: quizItems })
    const quizTab = wrapper
      .findAll('button')
      .find((button) => button.text().startsWith('刷题'))
    await quizTab.trigger('click')
    await flush()
    expect(getLearningRecords).toHaveBeenCalledWith(5, 'QUIZ', 20, 0)

    getLearningRecords.mockResolvedValueOnce({
      ...RECORDS,
      offset: 20,
      items: [
        {
          type: 'QUIZ',
          refId: 99,
          knowledgeBaseId: 5,
          knowledgeBaseName: '四大件',
          title: '第二页的题目',
          subject: '计算机网络',
          chapter: '网络层',
          tag: 'ARP 协议',
          correct: true,
          verdict: '答对',
          occurredAt: '2026-12-27T08:00:00Z',
        },
      ],
    })
    const moreButton = wrapper
      .findAll('button')
      .find((button) => button.text() === '加载更多')
    expect(moreButton).toBeTruthy()
    await moreButton.trigger('click')
    await flush()

    expect(getLearningRecords).toHaveBeenLastCalledWith(5, 'QUIZ', 20, 20)
    expect(wrapper.text()).toContain('第二页的题目')
    expect(wrapper.text()).toContain('刷题记录 1')
  })
})
