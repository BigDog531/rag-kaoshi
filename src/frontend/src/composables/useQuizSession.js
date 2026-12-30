import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  answerQuestion,
  deleteQuestion,
  generateQuestions,
  getFacets,
  getGenerationJob,
  getHistory,
  getOverview,
  getPractice,
  getRunningJob,
  getWrongQuestions,
  listWeakPoints,
} from '../api/quiz'
import { errorMessage } from '../api/http'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'
import { readStorage, writeStorage } from '../utils/storage'

const ALL_SCOPE = 'ALL'
const SCOPE_KEY = 'kaoyan-rag-quiz-scope'
const PRACTICE_LIMIT = 10
const HISTORY_PAGE_SIZE = 20
const WRONG_LIMIT = 50
const POLL_INTERVAL_MS = 2000
const POLL_MAX_TICKS = 150
const MODE_SMART = 'smart'
const MODE_WRONG = 'wrong'

const EMPTY_FILTERS = { subject: '', chapter: '', tag: '' }
const EMPTY_HISTORY = {
  total: 0,
  page: 1,
  size: HISTORY_PAGE_SIZE,
  correctCount: 0,
  accuracy: 0,
  avgDurationMs: 0,
  items: [],
}

/**
 * 刷题页状态机：范围、筛选、概览、薄弱点、练习、错题本、作答历史、出题任务轮询、作答。
 * 页面只负责渲染，异步与恢复逻辑集中在这里，便于单测和后续改协议。
 */
export function useQuizSession() {
  const store = useKnowledgeBaseStore()
  const route = useRoute()
  const { knowledgeBases, loading: loadingKbs } = store

  // 刷题页有自己的范围：除了具体知识库，还允许「全部知识库（含已删除）」。
  // 不复用全局 selectedKbId，避免其他页面拿到 'ALL'。
  const scope = ref(readStorage(SCOPE_KEY) ?? '')

  // 科目 / 章节 / 考点筛选：值来自后端 facets，不硬编码；空串表示不限。
  const filters = ref({ ...EMPTY_FILTERS })
  const facets = ref({ subjects: [] })
  // 练习模式：smart = 到期复习 + 新题；wrong = 错题重练（只出最近答错的题）。
  const mode = ref(MODE_SMART)

  const overview = ref(null)
  const weakPoints = ref([])
  const practice = ref({ dueCount: 0, items: [] })
  const answers = ref({})
  const wrongQuestions = ref({ total: 0, items: [] })
  const wrongLoading = ref(false)
  const history = ref({ ...EMPTY_HISTORY })
  const historyLoading = ref(false)
  const loading = ref(false)
  const refreshingPractice = ref(false)
  const deletingQuestionId = ref(null)
  const error = ref('')
  const notice = ref('')

  const generateCount = ref(10)
  const generating = ref(false)
  const pollTimedOut = ref(false)
  const job = ref(null)
  let pollTimer = null
  let pollCount = 0
  // 每次开始/停止轮询都递增；在途请求回来时序号不一致就丢弃，避免切库后回填旧任务。
  let pollSeq = 0
  // 恢复运行中任务时会把范围切到该任务所属知识库，临时压制 watcher 的清理逻辑。
  let suppressScopeReset = false
  // 每道题开始作答的时间戳，用于把本题用时随答案一起上报。
  const questionStartedAt = {}

  const countOptions = [5, 10]
  const scopeKbId = computed(() => {
    if (scope.value === ALL_SCOPE) return null
    const id = Number(scope.value)
    return Number.isFinite(id) && id > 0 ? id : null
  })
  const hasScope = computed(() => scope.value === ALL_SCOPE || scopeKbId.value !== null)
  const isAllScope = computed(() => scope.value === ALL_SCOPE)
  const canGenerate = computed(() => scopeKbId.value !== null && !generating.value)
  const noKnowledgeBase = computed(() => !loadingKbs.value && knowledgeBases.value.length === 0)

  const answeredCount = computed(
    () => practice.value.items.filter((item) => answers.value[item.questionId]?.result).length,
  )
  const submittingAnswer = computed(() =>
    Object.values(answers.value).some((state) => state?.submitting),
  )

  const subjectOptions = computed(() => facets.value.subjects || [])
  const chapterOptions = computed(() => {
    const subjects = subjectOptions.value
    if (filters.value.subject) {
      return subjects.find((item) => item.name === filters.value.subject)?.chapters || []
    }
    return subjects.flatMap((item) => item.chapters || [])
  })
  const tagOptions = computed(() => {
    if (filters.value.chapter) {
      return chapterOptions.value.find((item) => item.name === filters.value.chapter)?.tags || []
    }
    if (filters.value.subject) {
      return chapterOptions.value.flatMap((item) => item.tags || [])
    }
    return chapterOptions.value.flatMap((item) => item.tags || [])
  })
  const hasActiveFilter = computed(
    () => !!(filters.value.subject || filters.value.chapter || filters.value.tag),
  )
  const isWrongMode = computed(() => mode.value === MODE_WRONG)

  const jobStatusLabel = computed(
    () =>
      ({
        RUNNING: '生成中',
        SUCCEEDED: '已完成',
        PARTIAL: '部分成功',
        FAILED: '失败',
      })[job.value?.status] || job.value?.status || '',
  )

  const jobStatusClass = computed(
    () =>
      ({
        RUNNING: 'badge-parsing',
        SUCCEEDED: 'badge-indexed',
        PARTIAL: 'badge-pending',
        FAILED: 'badge-failed',
      })[job.value?.status] || 'badge-pending',
  )

  const jobPercent = computed(() => {
    if (!job.value?.requestedCount) return 0
    return Math.min(100, Math.round((job.value.generatedCount / job.value.requestedCount) * 100))
  })

  onMounted(async () => {
    await store.load()
    // 从学习闭环页带参数跳转（?kbId=&subject=&chapter=&tag=&mode=）时，先套用定向练习条件
    applyRouteQuery()
    const changed = initScope()
    if (!changed) {
      await refreshAll()
    }
    await resumeRunningJob()
  })

  onBeforeUnmount(stopPolling)

  // 已在刷题页时再次带参数跳转（如从学习闭环点另一个薄弱考点），重新套用筛选
  if (route) {
    watch(
      () => route.fullPath,
      async () => {
        if (route.name !== 'quiz' || !hasRouteQuery()) return
        stopPolling()
        pollTimedOut.value = false
        generating.value = false
        job.value = null
        error.value = ''
        notice.value = ''
        answers.value = {}
        practice.value = { dueCount: 0, items: [] }
        filters.value = { ...EMPTY_FILTERS }
        mode.value = MODE_SMART
        applyRouteQuery()
        await refreshAll()
      },
    )
  }

  watch(scope, async () => {
    if (suppressScopeReset) {
      suppressScopeReset = false
      return
    }
    stopPolling()
    pollTimedOut.value = false
    generating.value = false
    job.value = null
    answers.value = {}
    practice.value = { dueCount: 0, items: [] }
    filters.value = { ...EMPTY_FILTERS }
    mode.value = MODE_SMART
    error.value = ''
    notice.value = ''
    await refreshAll()
  })

  watch(scope, persistScope)

  // 科目变了，章节/考点可能不再属于该科目，直接清空避免查出空集。
  // facets 还没加载时（例如从学习闭环带参数跳转刚套用筛选）不做清理，避免把带过来的章节/考点冲掉。
  watch(
    () => filters.value.subject,
    () => {
      if (!subjectOptions.value.length) return
      if (filters.value.chapter && !chapterOptions.value.some((c) => c.name === filters.value.chapter)) {
        filters.value.chapter = ''
      }
      if (filters.value.tag && !tagOptions.value.some((t) => t.name === filters.value.tag)) {
        filters.value.tag = ''
      }
    },
  )
  watch(
    () => filters.value.chapter,
    () => {
      if (!subjectOptions.value.length) return
      if (filters.value.tag && !tagOptions.value.some((t) => t.name === filters.value.tag)) {
        filters.value.tag = ''
      }
    },
  )

  function hasRouteQuery() {
    const query = route?.query
    if (!query) return false
    return !!(query.kbId || query.subject || query.chapter || query.tag || query.mode)
  }

  /**
   * 套用路由参数做定向练习：kbId 切知识库范围，subject/chapter/tag 设筛选，mode=wrong 切错题重练。
   * 返回是否套用了参数；范围变化时用 suppressScopeReset 避免 scope watcher 把筛选又清空。
   */
  function applyRouteQuery() {
    const query = route?.query
    if (!query || !hasRouteQuery()) return false
    let applied = false
    if (query.kbId) {
      const kb = String(query.kbId)
      const valid = kb === ALL_SCOPE || knowledgeBases.value.some((item) => String(item.id) === kb)
      if (valid && kb !== scope.value) {
        suppressScopeReset = true
        scope.value = kb
        answers.value = {}
        practice.value = { dueCount: 0, items: [] }
        filters.value = { ...EMPTY_FILTERS }
        mode.value = MODE_SMART
        applied = true
      }
    }
    if (query.subject || query.chapter || query.tag) {
      filters.value = {
        subject: query.subject ? String(query.subject) : '',
        chapter: query.chapter ? String(query.chapter) : '',
        tag: query.tag ? String(query.tag) : '',
      }
      applied = true
    }
    if (query.mode === MODE_WRONG) {
      mode.value = MODE_WRONG
      applied = true
    }
    return applied
  }

  /** 让上次选择的范围继续有效；知识库被删或首次进入时退回第一个库，全删则退到全库视图。 */
  function initScope() {
    if (scope.value === ALL_SCOPE) return false
    const exists = knowledgeBases.value.some((kb) => String(kb.id) === scope.value)
    if (exists) return false
    // 库全被删时退到全库视图，归档的学习记录仍可复习。
    scope.value = knowledgeBases.value.length ? String(knowledgeBases.value[0].id) : ALL_SCOPE
    return true
  }

  function persistScope(value) {
    writeStorage(SCOPE_KEY, value)
  }

  async function refreshAll() {
    if (!hasScope.value) {
      overview.value = null
      weakPoints.value = []
      practice.value = { dueCount: 0, items: [] }
      facets.value = { subjects: [] }
      wrongQuestions.value = { total: 0, items: [] }
      history.value = { ...EMPTY_HISTORY }
      return
    }
    loading.value = true
    try {
      await Promise.all([
        loadOverview(),
        loadWeakPoints(),
        loadFacets(),
        loadPractice(),
        loadWrongQuestions(),
        loadHistory(1),
      ])
    } catch (e) {
      error.value = errorMessage(e, '加载学习数据失败')
    } finally {
      loading.value = false
    }
  }

  async function loadOverview() {
    if (!hasScope.value) return
    overview.value = await getOverview(scopeKbId.value)
  }

  async function loadWeakPoints() {
    if (!hasScope.value) return
    weakPoints.value = await listWeakPoints(scopeKbId.value)
  }

  async function loadFacets() {
    if (!hasScope.value) return
    const data = await getFacets(scopeKbId.value)
    facets.value = { subjects: data?.subjects || [] }
  }

  async function loadPractice() {
    if (!hasScope.value) return
    await fetchPractice([])
  }

  async function loadWrongQuestions() {
    if (!hasScope.value) return
    wrongLoading.value = true
    try {
      wrongQuestions.value = await getWrongQuestions(
        scopeKbId.value,
        filters.value,
        WRONG_LIMIT,
        0,
      )
    } catch (e) {
      error.value = errorMessage(e, '加载错题失败')
    } finally {
      wrongLoading.value = false
    }
  }

  async function loadHistory(page = 1) {
    if (!hasScope.value) return
    historyLoading.value = true
    try {
      history.value = await getHistory(scopeKbId.value, filters.value, page, HISTORY_PAGE_SIZE)
    } catch (e) {
      error.value = errorMessage(e, '加载作答历史失败')
    } finally {
      historyLoading.value = false
    }
  }

  /** 筛选变更后：重新拉当前模式的练习、错题本与历史第一页。 */
  async function applyFilters() {
    if (!hasScope.value || loading.value || generating.value) return
    error.value = ''
    notice.value = ''
    loading.value = true
    try {
      await Promise.all([loadPractice(), loadWrongQuestions(), loadHistory(1)])
    } catch (e) {
      error.value = errorMessage(e, '筛选加载失败')
    } finally {
      loading.value = false
    }
  }

  function resetFilters() {
    filters.value = { ...EMPTY_FILTERS }
    return applyFilters()
  }

  /** 切换练习模式：错题重练时只出错题本里的题；切回 smart 恢复正常队列。 */
  async function setMode(nextMode) {
    const normalized = nextMode === MODE_WRONG ? MODE_WRONG : MODE_SMART
    if (mode.value === normalized) return
    if (submittingAnswer.value) {
      notice.value = '答案提交中，请稍候再切换。'
      return
    }
    mode.value = normalized
    error.value = ''
    notice.value = ''
    loading.value = true
    try {
      await fetchPractice([])
      if (normalized === MODE_WRONG && !practice.value.items.length) {
        notice.value = '当前筛选下没有待重练的错题。'
      }
    } catch (e) {
      error.value = errorMessage(e, '切换练习模式失败')
    } finally {
      loading.value = false
    }
  }

  /** 顶部「刷新」：未作答时换一组新题；已有作答时只刷新统计，避免冲掉答案。 */
  async function refreshPage() {
    if (!hasScope.value || loading.value || generating.value || refreshingPractice.value) return
    if (submittingAnswer.value) {
      notice.value = '答案提交中，请稍候再刷新。'
      return
    }
    error.value = ''
    notice.value = ''
    loading.value = true
    try {
      if (answeredCount.value === 0) {
        const currentIds = currentQuestionIds()
        const next = await fetchPractice(currentIds)
        await Promise.all([
          loadOverview(),
          loadWeakPoints(),
          loadWrongQuestions(),
          loadHistory(history.value.page || 1),
        ])
        if (currentIds.length && next.items.length && sameQuestionSet(next.items, currentIds)) {
          notice.value = '这个库暂时没有更多新题了，已重新载入当前题目。'
        }
      } else {
        await Promise.all([
          loadOverview(),
          loadWeakPoints(),
          loadWrongQuestions(),
          loadHistory(history.value.page || 1),
        ])
        notice.value = '已刷新统计；当前题目已有作答，未更换题目。'
      }
    } catch (e) {
      error.value = errorMessage(e, '刷新学习数据失败')
    } finally {
      loading.value = false
    }
  }

  /** 「换一组」：把当前题目 ID 交给后端排除，未作答时也能换出新题。 */
  async function refreshPractice() {
    if (!hasScope.value || loading.value || generating.value || refreshingPractice.value) return
    if (submittingAnswer.value) {
      notice.value = '答案提交中，请稍候再换一组。'
      return
    }
    const currentIds = currentQuestionIds()
    error.value = ''
    notice.value = ''
    refreshingPractice.value = true
    try {
      const next = await fetchPractice(currentIds)
      if (currentIds.length && next.items.length && sameQuestionSet(next.items, currentIds)) {
        notice.value = isWrongMode.value
          ? '错题已全部练过一遍，已重新载入当前错题。'
          : '这个库暂时没有更多新题了，已重新载入当前题目。'
      } else if (isWrongMode.value && !next.items.length && currentIds.length) {
        notice.value = '当前筛选下没有待重练的错题。'
      }
    } catch (e) {
      error.value = errorMessage(e, '换一组题目失败')
    } finally {
      refreshingPractice.value = false
    }
  }

  function currentQuestionIds() {
    return practice.value.items.map((item) => item.questionId)
  }

  /** 只有带筛选或错题模式时才传第 4 个参数，保持无筛选调用与旧协议一致。 */
  function practiceOptions() {
    const options = {}
    if (filters.value.subject) options.subject = filters.value.subject
    if (filters.value.chapter) options.chapter = filters.value.chapter
    if (filters.value.tag) options.tag = filters.value.tag
    if (mode.value === MODE_WRONG) options.mode = MODE_WRONG
    return Object.keys(options).length ? options : null
  }

  async function fetchPractice(excludeIds) {
    const options = practiceOptions()
    const next = options
      ? await getPractice(scopeKbId.value, PRACTICE_LIMIT, excludeIds, options)
      : await getPractice(scopeKbId.value, PRACTICE_LIMIT, excludeIds)
    answers.value = {}
    practice.value = next
    const now = Date.now()
    for (const item of next.items || []) {
      questionStartedAt[item.questionId] = now
    }
    return next
  }

  function sameQuestionSet(items, ids) {
    if (items.length !== ids.length) return false
    const set = new Set(ids)
    return items.every((item) => set.has(item.questionId))
  }

  async function generate() {
    if (!canGenerate.value) return
    error.value = ''
    notice.value = ''
    pollTimedOut.value = false
    generating.value = true
    job.value = null
    try {
      job.value = await generateQuestions({
        knowledgeBaseId: scopeKbId.value,
        count: generateCount.value,
      })
      startPolling()
    } catch (e) {
      if (e?.response?.status === 409 && (await resumeRunningJob())) {
        return
      }
      generating.value = false
      error.value = errorMessage(e, '提交出题任务失败')
    }
  }

  /** 页面刷新或 409 后接管仍在运行的任务；没有任务返回 false。 */
  async function resumeRunningJob() {
    let running
    try {
      running = await getRunningJob()
    } catch {
      return false
    }
    if (!running) return false
    const runningKbId = running.knowledgeBaseId == null ? null : String(running.knowledgeBaseId)
    if (runningKbId && runningKbId !== scope.value) {
      const exists = knowledgeBases.value.some((kb) => String(kb.id) === runningKbId)
      if (!exists) {
        notice.value = `出题任务 #${running.jobId} 所属知识库已删除，无法继续查看进度。`
        return false
      }
      // 任务归属另一个库：把范围切过去一起刷新，避免任务卡片与下方学习数据对不上。
      suppressScopeReset = true
      scope.value = runningKbId
      answers.value = {}
      practice.value = { dueCount: 0, items: [] }
      error.value = ''
      notice.value = ''
      await refreshAll()
    }
    job.value = running
    generating.value = true
    pollTimedOut.value = false
    startPolling()
    return true
  }

  function continuePolling() {
    if (!job.value || job.value.status !== 'RUNNING') return
    pollTimedOut.value = false
    notice.value = ''
    startPolling()
  }

  function startPolling() {
    stopPolling()
    pollCount = 0
    const seq = ++pollSeq
    pollTimer = setInterval(() => pollJob(seq), POLL_INTERVAL_MS)
  }

  function stopPolling() {
    // 序号先失效，再清定时器；在途请求返回时会因序号不一致被丢弃。
    pollSeq += 1
    if (pollTimer) {
      clearInterval(pollTimer)
      pollTimer = null
    }
  }

  async function pollJob(seq) {
    const jobId = job.value?.jobId
    if (!jobId) {
      stopPolling()
      return
    }
    pollCount += 1
    let next
    try {
      next = await getGenerationJob(jobId)
    } catch (e) {
      if (seq !== pollSeq) return
      stopPolling()
      generating.value = false
      error.value = errorMessage(e, '查询出题进度失败')
      return
    }
    if (seq !== pollSeq) return
    job.value = next
    if (next.status !== 'RUNNING') {
      stopPolling()
      generating.value = false
      pollTimedOut.value = false
      if (next.status === 'SUCCEEDED') {
        notice.value = `已生成 ${next.generatedCount} 道题。`
      } else if (next.status === 'PARTIAL') {
        notice.value = `生成 ${next.generatedCount} 道，失败 ${next.failedCount} 道。${next.errorMessage || ''}`
      } else {
        notice.value = `生成失败：${next.errorMessage || '请检查模型配置与资料是否已入库。'}`
      }
      if (answeredCount.value > 0) {
        // 当前题目已经作答，刷新整组会把答案冲掉；只更新统计，提示用户手动换题。
        await Promise.all([loadOverview(), loadWeakPoints(), loadFacets()])
        notice.value += ' 当前题目已有作答，已保留；点「换一组」查看新题。'
      } else {
        await refreshAll()
      }
      return
    }
    if (pollCount >= POLL_MAX_TICKS) {
      stopPolling()
      generating.value = false
      pollTimedOut.value = true
      notice.value = '出题仍在后台执行，可点「继续等待」或稍后刷新页面查看结果。'
    }
  }

  async function choose(item, key) {
    const state = answers.value[item.questionId]
    if (state?.result || state?.submitting) return
    const now = Date.now()
    const startedAt = questionStartedAt[item.questionId] ?? now
    const elapsedMs = Math.max(0, now - startedAt)
    answers.value = {
      ...answers.value,
      [item.questionId]: { selected: key, submitting: true },
    }
    try {
      const result = await answerQuestion(item.questionId, key, elapsedMs)
      answers.value = {
        ...answers.value,
        [item.questionId]: { selected: key, result },
      }
      delete questionStartedAt[item.questionId]
      await Promise.all([
        loadOverview(),
        loadWeakPoints(),
        loadWrongQuestions(),
        loadHistory(history.value.page || 1),
      ])
    } catch (e) {
      answers.value = {
        ...answers.value,
        [item.questionId]: { selected: key, error: errorMessage(e, '提交答案失败') },
      }
    }
  }

  /** 删除单题：资料过时或来源已删除时由用户决定是否移除，避免旧题一直留在练习队列。 */
  async function removeQuestion(item) {
    if (!item || deletingQuestionId.value) return
    const hint = item.sourceDeleted
      ? '该题的资料已删除，删除后题目与当时的资料快照都会移除。'
      : '删除后题目和它的作答记录会一并移除（薄弱点统计保留）。'
    if (!window.confirm(`确认删除这道题？\n\n${hint}`)) return
    error.value = ''
    notice.value = ''
    deletingQuestionId.value = item.questionId
    try {
      await deleteQuestion(item.questionId)
      practice.value = {
        ...practice.value,
        items: practice.value.items.filter((question) => question.questionId !== item.questionId),
      }
      const nextAnswers = { ...answers.value }
      delete nextAnswers[item.questionId]
      answers.value = nextAnswers
      notice.value = '已删除该题目'
      await Promise.all([
        loadOverview(),
        loadWeakPoints(),
        loadFacets(),
        loadWrongQuestions(),
        loadHistory(1),
      ])
    } catch (e) {
      error.value = errorMessage(e, '删除题目失败')
    } finally {
      deletingQuestionId.value = null
    }
  }

  function optionClass(item, option) {
    const state = answers.value[item.questionId]
    if (!state) return ''
    if (state.result) {
      if (option.key === state.result.correctOption) return 'correct'
      if (option.key === state.selected) return 'wrong'
      return ''
    }
    return option.key === state.selected ? 'selected' : ''
  }

  return {
    ALL_SCOPE,
    MODE_SMART,
    MODE_WRONG,
    scope,
    knowledgeBases,
    loadingKbs,
    filters,
    facets,
    subjectOptions,
    chapterOptions,
    tagOptions,
    hasActiveFilter,
    mode,
    isWrongMode,
    overview,
    weakPoints,
    practice,
    answers,
    wrongQuestions,
    wrongLoading,
    history,
    historyLoading,
    loading,
    refreshingPractice,
    deletingQuestionId,
    error,
    notice,
    generateCount,
    countOptions,
    generating,
    pollTimedOut,
    job,
    hasScope,
    isAllScope,
    canGenerate,
    noKnowledgeBase,
    answeredCount,
    jobStatusLabel,
    jobStatusClass,
    jobPercent,
    refreshAll,
    refreshPage,
    loadWeakPoints,
    loadWrongQuestions,
    loadHistory,
    applyFilters,
    resetFilters,
    setMode,
    refreshPractice,
    generate,
    continuePolling,
    choose,
    removeQuestion,
    optionClass,
    masteryLabel,
    formatTime,
    formatDuration,
  }
}

function masteryLabel(mastery) {
  return mastery >= 5 ? '已掌握' : `${mastery}/5`
}

function formatTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('zh-CN', { hour12: false })
}

function formatDuration(ms) {
  if (!Number.isFinite(ms) || ms <= 0) return '—'
  const seconds = Math.round(ms / 1000)
  if (seconds < 60) return `${seconds} 秒`
  const minutes = Math.floor(seconds / 60)
  const rest = seconds % 60
  return rest ? `${minutes} 分 ${rest} 秒` : `${minutes} 分`
}
