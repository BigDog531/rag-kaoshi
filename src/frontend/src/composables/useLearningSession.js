import { computed, onMounted, ref, watch } from 'vue'
import {
  completeReviewTask,
  generateReviewTasks,
  getLearningOverview,
  getLearningRecords,
  getWeakChapters,
  listReviewTasks,
} from '../api/learning'
import { errorMessage } from '../api/http'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const RECORD_PAGE_SIZE = 20

function emptyRecords() {
  return {
    total: 0,
    limit: RECORD_PAGE_SIZE,
    offset: 0,
    counts: { quiz: 0, analysis: 0, chat: 0, total: 0 },
    items: [],
  }
}

function emptyTasks() {
  return { openCount: 0, doneCount: 0, items: [] }
}

/**
 * 学习闭环页状态：统一学习记录 → 薄弱章节 → 复习任务 → 反馈 → 下一步建议。
 * 页面只负责渲染；生成/完成任务后自动重拉总览与任务列表，保持闭环数据一致。
 */
export function useLearningSession() {
  const store = useKnowledgeBaseStore()
  const { knowledgeBases, selectedKbId, loading: loadingKbs } = store

  const overview = ref(null)
  const weakChapters = ref([])
  const tasks = ref(emptyTasks())
  const records = ref(emptyRecords())
  const recordType = ref('ALL')
  const loading = ref(false)
  const loadingMore = ref(false)
  const loadingType = ref(false)
  const generating = ref(false)
  const generatingChapter = ref('')
  const completingId = ref(null)
  const generateCount = ref(3)
  const countOptions = [1, 2, 3, 5]
  const error = ref('')
  const notice = ref('')

  // 首次进入时 store.load 可能会改 selectedKbId，此时由 onMounted 统一加载，避免重复请求
  let initializing = false

  const kbId = computed(() => {
    const value = Number(selectedKbId.value)
    return Number.isFinite(value) && value > 0 ? value : null
  })
  const hasKb = computed(() => kbId.value !== null)
  const noKnowledgeBase = computed(() => !loadingKbs.value && knowledgeBases.value.length === 0)
  const openTasks = computed(() => tasks.value.items.filter((item) => item.status === 'OPEN'))
  const doneTasks = computed(() => tasks.value.items.filter((item) => item.status === 'DONE'))
  const hasMoreRecords = computed(() => records.value.items.length < records.value.total)
  const nextAction = computed(() => overview.value?.nextAction || null)

  watch(kbId, async () => {
    if (initializing) return
    error.value = ''
    notice.value = ''
    recordType.value = 'ALL'
    await reload()
  })

  onMounted(async () => {
    initializing = true
    await store.load()
    initializing = false
    await reload()
  })

  async function reload() {
    if (!kbId.value) {
      overview.value = null
      weakChapters.value = []
      tasks.value = emptyTasks()
      records.value = emptyRecords()
      return
    }
    loading.value = true
    error.value = ''
    try {
      // 总览已经带回完整薄弱章节（allWeakChapters），与 /weak-chapters 同源同序，不再重复请求一次；
      // 老响应没有该字段时仍回落到单独请求，保持兼容。
      await Promise.all([loadOverview(), loadTasks(), loadRecords(true)])
      if (!Array.isArray(overview.value?.allWeakChapters)) {
        await loadWeakChapters()
      }
    } catch (e) {
      error.value = errorMessage(e, '加载学习闭环数据失败')
    } finally {
      loading.value = false
    }
  }

  async function loadOverview() {
    const data = await getLearningOverview(kbId.value)
    overview.value = data
    if (Array.isArray(data?.allWeakChapters)) {
      weakChapters.value = data.allWeakChapters
    }
  }

  async function loadWeakChapters() {
    const data = await getWeakChapters(kbId.value)
    weakChapters.value = Array.isArray(data) ? data : []
  }

  async function loadTasks() {
    const data = await listReviewTasks(kbId.value)
    tasks.value = data || emptyTasks()
  }

  async function loadRecords(reset) {
    const offset = reset ? 0 : records.value.items.length
    const data = await getLearningRecords(kbId.value, recordType.value, RECORD_PAGE_SIZE, offset)
    records.value = reset
      ? data
      : { ...data, items: [...records.value.items, ...(data.items || [])] }
    return data
  }

  async function refresh() {
    if (!kbId.value || loading.value) return
    error.value = ''
    notice.value = ''
    await reload()
  }

  /** 切换统一学习记录的类型筛选（ALL / QUIZ / ANALYSIS / CHAT）。 */
  async function setRecordType(type) {
    const next = type || 'ALL'
    if (recordType.value === next || loadingType.value || !kbId.value) return
    recordType.value = next
    error.value = ''
    loadingType.value = true
    try {
      await loadRecords(true)
    } catch (e) {
      error.value = errorMessage(e, '加载学习记录失败')
    } finally {
      loadingType.value = false
    }
  }

  /** 加载更多学习记录（追加到时间线末尾）。 */
  async function loadMoreRecords() {
    if (!kbId.value || loadingMore.value || !hasMoreRecords.value) return
    error.value = ''
    loadingMore.value = true
    try {
      await loadRecords(false)
    } catch (e) {
      error.value = errorMessage(e, '加载更多记录失败')
    } finally {
      loadingMore.value = false
    }
  }

  /** 生成针对性复习任务；chapter 为空表示按全部薄弱章节生成，count 默认取页面选择。 */
  async function generateTasks(chapter = null, count = null) {
    if (!kbId.value || generating.value) return
    error.value = ''
    notice.value = ''
    generating.value = true
    generatingChapter.value = chapter || ''
    try {
      const result = await generateReviewTasks({
        knowledgeBaseId: kbId.value,
        chapter: chapter || null,
        count: count ?? generateCount.value,
      })
      notice.value = result?.message || `已生成 ${result?.created ?? 0} 个复习任务`
      await Promise.all([loadOverview(), loadTasks()])
    } catch (e) {
      error.value = errorMessage(e, '生成复习任务失败')
    } finally {
      generating.value = false
      generatingChapter.value = ''
    }
  }

  /** 手动完成「回看」任务（REVIEW）；练习任务由答题自动推进，后端会拒绝手动完成。 */
  async function completeTask(task) {
    if (!task || completingId.value) return
    error.value = ''
    notice.value = ''
    completingId.value = task.id
    try {
      const done = await completeReviewTask(task.id)
      notice.value = done?.feedback || '已完成回看任务'
      await Promise.all([loadOverview(), loadTasks()])
    } catch (e) {
      error.value = errorMessage(e, '完成任务失败')
    } finally {
      completingId.value = null
    }
  }

  /** 拼刷题页的定向练习链接：带上知识库与考点/章节，进入后直接出对应题目。 */
  function practiceRoute(target = {}) {
    const query = { kbId: String(kbId.value ?? '') }
    if (target.subject) query.subject = target.subject
    if (target.chapter) query.chapter = target.chapter
    if (target.tag) query.tag = target.tag
    if (target.mode) query.mode = target.mode
    return { path: '/quiz', query }
  }

  return {
    knowledgeBases,
    loadingKbs,
    selectedKbId,
    kbId,
    hasKb,
    noKnowledgeBase,
    overview,
    weakChapters,
    tasks,
    openTasks,
    doneTasks,
    records,
    recordType,
    loading,
    loadingMore,
    loadingType,
    generating,
    generatingChapter,
    completingId,
    generateCount,
    countOptions,
    error,
    notice,
    hasMoreRecords,
    nextAction,
    refresh,
    setRecordType,
    loadMoreRecords,
    generateTasks,
    completeTask,
    practiceRoute,
    levelLabel,
    levelClass,
    recordTypeLabel,
    formatTime,
  }
}

export function levelLabel(level) {
  return { WEAK: '薄弱', MEDIUM: '待巩固', GOOD: '良好' }[level] || level || '—'
}

export function levelClass(level) {
  return { WEAK: 'badge-failed', MEDIUM: 'badge-pending', GOOD: 'badge-indexed' }[level] || 'badge-muted'
}

export function recordTypeLabel(type) {
  return { QUIZ: '刷题', ANALYSIS: '资料分析', CHAT: '知识问答' }[type] || type || '—'
}

export function formatTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('zh-CN', { hour12: false })
}
