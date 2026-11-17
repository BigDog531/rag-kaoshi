<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import {
  answerQuestion,
  generateQuestions,
  getGenerationJob,
  getOverview,
  getPractice,
  listWeakPoints,
} from '../api/quiz'
import { errorMessage } from '../api/http'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading: loadingKbs } = store

const overview = ref(null)
const weakPoints = ref([])
const practice = ref({ dueCount: 0, items: [] })
const answers = ref({})
const loading = ref(false)
const error = ref('')
const notice = ref('')

const generateCount = ref(10)
const generating = ref(false)
const job = ref(null)
let pollTimer = null
let pollCount = 0

const countOptions = [5, 10]
const canGenerate = computed(() => !!selectedKbId.value && !generating.value)
const noKnowledgeBase = computed(() => !loadingKbs.value && knowledgeBases.value.length === 0)

const answeredCount = computed(
  () => practice.value.items.filter((item) => answers.value[item.questionId]?.result).length,
)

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
  await refreshAll()
})

onBeforeUnmount(stopPolling)

watch(selectedKbId, async () => {
  stopPolling()
  generating.value = false
  job.value = null
  answers.value = {}
  practice.value = { dueCount: 0, items: [] }
  error.value = ''
  notice.value = ''
  await refreshAll()
})

async function refreshAll() {
  if (!selectedKbId.value) {
    overview.value = null
    weakPoints.value = []
    practice.value = { dueCount: 0, items: [] }
    return
  }
  loading.value = true
  try {
    await Promise.all([loadOverview(), loadWeakPoints(), loadPractice()])
  } catch (e) {
    error.value = errorMessage(e, '加载学习数据失败')
  } finally {
    loading.value = false
  }
}

async function loadOverview() {
  if (!selectedKbId.value) return
  overview.value = await getOverview(selectedKbId.value)
}

async function loadWeakPoints() {
  if (!selectedKbId.value) return
  weakPoints.value = await listWeakPoints(selectedKbId.value)
}

async function loadPractice() {
  if (!selectedKbId.value) return
  answers.value = {}
  practice.value = await getPractice(selectedKbId.value, 10)
}

async function generate() {
  if (!canGenerate.value) return
  error.value = ''
  notice.value = ''
  generating.value = true
  job.value = null
  try {
    job.value = await generateQuestions({
      knowledgeBaseId: Number(selectedKbId.value),
      count: generateCount.value,
    })
    startPolling()
  } catch (e) {
    generating.value = false
    error.value = errorMessage(e, '提交出题任务失败')
  }
}

function startPolling() {
  stopPolling()
  pollCount = 0
  pollTimer = setInterval(pollJob, 2000)
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function pollJob() {
  if (!job.value) {
    stopPolling()
    return
  }
  pollCount += 1
  try {
    job.value = await getGenerationJob(job.value.jobId)
    if (job.value.status !== 'RUNNING') {
      stopPolling()
      generating.value = false
      if (job.value.status === 'SUCCEEDED') {
        notice.value = `已生成 ${job.value.generatedCount} 道题。`
      } else if (job.value.status === 'PARTIAL') {
        notice.value = job.value.failedCount > 0
          ? `生成 ${job.value.generatedCount} 道，失败 ${job.value.failedCount} 道。${
              job.value.errorMessage || ''
            }`
          : `已生成 ${job.value.generatedCount} 道，未达到目标数量。${job.value.errorMessage || ''}`
      } else {
        notice.value = `生成失败：${job.value.errorMessage || '请检查模型配置与资料是否已入库。'}`
      }
      await refreshAll()
      return
    }
    if (pollCount >= 150) {
      stopPolling()
      generating.value = false
      notice.value = '出题仍在后台运行，可稍后刷新页面查看结果。'
    }
  } catch (e) {
    stopPolling()
    generating.value = false
    error.value = errorMessage(e, '查询出题进度失败')
  }
}

async function choose(item, key) {
  const state = answers.value[item.questionId]
  if (state?.result || state?.submitting) return
  answers.value = {
    ...answers.value,
    [item.questionId]: { selected: key, submitting: true },
  }
  try {
    const result = await answerQuestion(item.questionId, key)
    answers.value = {
      ...answers.value,
      [item.questionId]: { selected: key, result },
    }
    await Promise.all([loadOverview(), loadWeakPoints()])
  } catch (e) {
    answers.value = {
      ...answers.value,
      [item.questionId]: { selected: key, error: errorMessage(e, '提交答案失败') },
    }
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

function masteryLabel(mastery) {
  return mastery >= 5 ? '已掌握' : `${mastery}/5`
}

function formatTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('zh-CN', { hour12: false })
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>刷题与复习</h2>
      <p class="subtitle">
        题目只从你上传的资料原文出，作答后才给出答案与原文引用；连续答对 5 次才算掌握。
      </p>
    </header>

    <section class="card quiz-card quiz-toolbar">
      <div class="field">
        <label class="field-label" for="quiz-kb">知识库</label>
        <select id="quiz-kb" v-model="selectedKbId" :disabled="loadingKbs || generating">
          <option v-if="!knowledgeBases.length" value="">暂无知识库</option>
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
      </div>
      <div class="field">
        <label class="field-label" for="quiz-count">本轮题量</label>
        <select id="quiz-count" v-model.number="generateCount" :disabled="generating">
          <option v-for="count in countOptions" :key="count" :value="count">{{ count }} 道</option>
        </select>
      </div>
      <button class="primary-button" :disabled="!canGenerate" @click="generate">
        {{ generating ? '生成中…' : '生成题目' }}
      </button>
    </section>

    <p v-if="noKnowledgeBase" class="hint">
      还没有知识库。先到
      <RouterLink to="/upload" class="link-button">资料上传</RouterLink>
      建库并上传资料，再回来出题。
    </p>

    <p v-if="error" class="message error">{{ error }}</p>
    <p v-if="notice" class="message success">{{ notice }}</p>

    <section v-if="generating || job" class="card quiz-card">
      <div class="section-header">
        <strong>出题任务{{ job ? ` #${job.jobId}` : '' }}</strong>
        <span v-if="job" class="badge" :class="jobStatusClass">{{ jobStatusLabel }}</span>
      </div>
      <p v-if="!job" class="hint">正在提交任务…</p>
      <template v-else>
        <div class="progress">
          <div class="progress-bar" :style="{ width: `${jobPercent}%` }"></div>
          <div class="progress-text">
            {{ job.generatedCount }} / {{ job.requestedCount }} 道
            <span v-if="job.failedCount">（失败 {{ job.failedCount }}）</span>
          </div>
        </div>
        <p v-if="job.errorMessage" class="hint">{{ job.errorMessage }}</p>
      </template>
    </section>

    <section v-if="selectedKbId" class="card quiz-card">
      <div class="section-header">
        <h3>学习概览</h3>
        <button class="ghost-button" :disabled="loading" @click="refreshAll">刷新</button>
      </div>
      <div v-if="overview" class="quiz-stats">
        <div class="quiz-stat">
          <span class="quiz-stat-label">今日待复习</span>
          <strong class="quiz-stat-value">{{ overview.dueCount }}</strong>
          <span class="hint">个到期考点标签</span>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">未掌握</span>
          <strong class="quiz-stat-value">{{ overview.unmasteredCount }}</strong>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">已掌握</span>
          <strong class="quiz-stat-value">{{ overview.masteredCount }}</strong>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">未作答</span>
          <strong class="quiz-stat-value">{{ overview.unansweredCount }}</strong>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">题库总量</span>
          <strong class="quiz-stat-value">{{ overview.totalQuestions }}</strong>
        </div>
      </div>
      <p v-else class="hint">加载中…</p>
    </section>

    <section v-if="selectedKbId" class="card quiz-card">
      <div class="section-header">
        <div>
          <h3>今日练习</h3>
          <p class="hint">
            到期复习优先（{{ practice.dueCount }} 个标签），不足用未作答新题补足；已答
            {{ answeredCount }} / {{ practice.items.length }}。
          </p>
        </div>
        <button class="ghost-button" :disabled="loading || generating" @click="loadPractice">
          换一组
        </button>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="!practice.items.length" class="hint">
        还没有可练习的题目。先点上方「生成题目」，或等待资料解析完成。
      </p>

      <article
        v-for="(item, index) in practice.items"
        :key="item.questionId"
        class="quiz-question"
      >
        <div class="quiz-question-head">
          <span class="quiz-index">第 {{ index + 1 }} 题</span>
          <span class="badge" :class="item.review ? 'badge-chunked' : 'badge-pending'">
            {{ item.review ? '到期复习' : '新题' }}
          </span>
          <span class="badge badge-indexed">{{ item.tag }}</span>
          <span v-if="item.sourceDeleted" class="badge badge-failed">来源已删除</span>
          <span v-if="item.chapterPath" class="hint">{{ item.chapterPath }}</span>
        </div>

        <p class="quiz-stem">{{ item.stem }}</p>

        <div class="quiz-options">
          <button
            v-for="option in item.options"
            :key="option.key"
            class="quiz-option"
            :class="optionClass(item, option)"
            :disabled="!!answers[item.questionId]?.result || answers[item.questionId]?.submitting"
            @click="choose(item, option.key)"
          >
            <span class="quiz-option-key">{{ option.key }}</span>
            <span>{{ option.text }}</span>
          </button>
        </div>

        <p v-if="answers[item.questionId]?.submitting" class="hint">判分中…</p>
        <p v-if="answers[item.questionId]?.error" class="message error">
          {{ answers[item.questionId].error }}
        </p>

        <div v-if="answers[item.questionId]?.result" class="quiz-result">
          <p
            class="message"
            :class="answers[item.questionId].result.correct ? 'success' : 'error'"
          >
            {{
              answers[item.questionId].result.correct
                ? '答对了'
                : `答错了，正确答案是 ${answers[item.questionId].result.correctOption}`
            }}
          </p>
          <p class="quiz-explanation">{{ answers[item.questionId].result.explanation }}</p>
          <blockquote class="quiz-quote">
            <p class="quiz-quote-label">原文依据</p>
            <p>{{ answers[item.questionId].result.sourceQuote }}</p>
            <p class="hint">
              {{ answers[item.questionId].result.sourceFileName }}
              <span v-if="answers[item.questionId].result.sourceDeleted">
                （来源已删除，以下为出题时快照）
              </span>
            </p>
          </blockquote>
          <details
            v-if="answers[item.questionId].result.sourceExcerpt"
            class="quiz-excerpt"
          >
            <summary>查看出题时的原文快照</summary>
            <pre>{{ answers[item.questionId].result.sourceExcerpt }}</pre>
          </details>
          <p class="quiz-mastery">
            <template v-if="answers[item.questionId].result.mastered">
              已掌握：连续答对 5 次，退出待复习队列。
            </template>
            <template v-else-if="answers[item.questionId].result.correct">
              连续答对 {{ answers[item.questionId].result.mastery }} 次，下次复习
              {{ formatTime(answers[item.questionId].result.nextReviewAt) }}。
            </template>
            <template v-else>
              掌握度归零，明天会再次安排这个考点的复习。
            </template>
          </p>
        </div>
      </article>
    </section>

    <section v-if="selectedKbId" class="card quiz-card">
      <div class="section-header">
        <h3>薄弱点</h3>
        <button class="ghost-button" :disabled="loading" @click="loadWeakPoints">刷新</button>
      </div>
      <p v-if="!weakPoints.length" class="hint">答几道题后，这里会按考点标签聚合你的掌握度。</p>
      <div v-else class="table-scroll">
        <table class="user-table">
          <thead>
            <tr>
              <th>标签</th>
              <th>掌握度</th>
              <th>答对</th>
              <th>答错</th>
              <th>下次复习</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="point in weakPoints" :key="point.id">
              <td>
                <span class="user-name">{{ point.tag }}</span>
                <div v-if="point.chapterPath" class="hint">{{ point.chapterPath }}</div>
              </td>
              <td>
                <span
                  class="badge"
                  :class="point.mastery >= 5 ? 'badge-indexed' : 'badge-pending'"
                >
                  {{ masteryLabel(point.mastery) }}
                </span>
              </td>
              <td>{{ point.correctCount }}</td>
              <td>{{ point.wrongCount }}</td>
              <td class="hint">{{ formatTime(point.nextReviewAt) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </main>
</template>

<style scoped>
.quiz-card {
  max-width: 860px;
}

.quiz-toolbar {
  flex-direction: row;
  align-items: flex-end;
  flex-wrap: wrap;
}

.quiz-toolbar .field {
  flex: 1;
  min-width: 180px;
}

.quiz-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: 12px;
}

.quiz-stat {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  background: var(--bg);
}

.quiz-stat-label {
  font-size: 13px;
  color: var(--text);
}

.quiz-stat-value {
  font-size: 22px;
  color: var(--text-h);
}

.quiz-question {
  border-top: 1px solid var(--border);
  padding-top: 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.quiz-question:first-of-type {
  border-top: none;
  padding-top: 0;
}

.quiz-question-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.quiz-index {
  font-weight: 700;
  color: var(--text-h);
}

.quiz-stem {
  color: var(--text-h);
  font-size: 16px;
  line-height: 1.7;
}

.quiz-options {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quiz-option {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  text-align: left;
  font: inherit;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg);
  color: var(--text-h);
  cursor: pointer;
}

.quiz-option:hover:not(:disabled) {
  border-color: var(--accent-border);
}

.quiz-option.selected {
  border-color: var(--accent);
  background: var(--accent-bg);
}

.quiz-option.correct {
  border-color: var(--ok-border);
  background: var(--ok-bg);
  color: var(--ok);
}

.quiz-option.wrong {
  border-color: var(--danger-border);
  background: var(--danger-bg);
  color: var(--danger);
}

.quiz-option:disabled {
  cursor: default;
}

.quiz-option-key {
  font-weight: 700;
}

.quiz-result {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quiz-explanation {
  color: var(--text-h);
  line-height: 1.7;
}

.quiz-quote {
  margin: 0;
  padding: 10px 12px;
  border-left: 3px solid var(--accent);
  border-radius: 0 8px 8px 0;
  background: var(--code-bg);
  font-size: 14px;
  line-height: 1.7;
}

.quiz-quote-label {
  font-weight: 600;
  color: var(--text-h);
  margin-bottom: 4px;
}

.quiz-excerpt summary {
  cursor: pointer;
  font-size: 13px;
  color: var(--accent);
  font-weight: 600;
}

.quiz-excerpt pre {
  white-space: pre-wrap;
  word-break: break-word;
  font: 13px/1.7 var(--sans);
  background: var(--code-bg);
  padding: 10px;
  border-radius: 8px;
  max-height: 260px;
  overflow: auto;
}

.quiz-mastery {
  font-size: 13px;
  color: var(--text);
}
</style>
