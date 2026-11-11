<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  autoScoreRun,
  createDataset,
  exportUrl,
  getRun,
  importDataset,
  listDatasets,
  listResults,
  listRuns,
  scoreResult,
  startRun,
} from '../api/eval'
import { errorMessage } from '../api/http'
import { listProfiles } from '../api/userLlm'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId } = store

const datasets = ref([])
const profiles = ref([])
const runs = ref([])
const selectedDatasetId = ref(null)
const selectedProfileIds = ref([])
const activeRun = ref(null)
const results = ref([])
const drafts = ref({})

const form = ref({ name: '', knowledgeBaseId: '', lines: '' })
const creating = ref(false)
const importing = ref(false)
const importFile = ref(null)
const importInput = ref(null)
const loading = ref(false)
const error = ref('')
const notice = ref('')

let pollTimer = null
let pollCount = 0
let autoPollTimer = null
let autoPollCount = 0

const selectedDataset = computed(
  () => datasets.value.find((item) => item.id === selectedDatasetId.value) ?? null,
)
const running = computed(() => activeRun.value?.status === 'RUNNING')
const autoScoring = computed(() => activeRun.value?.autoScoreStatus === 'RUNNING')
const canRun = computed(
  () => !!selectedDatasetId.value && selectedProfileIds.value.length > 0 && !running.value,
)
const canAutoScore = computed(
  () =>
    !!activeRun.value &&
    activeRun.value.status !== 'RUNNING' &&
    results.value.some((row) => row.success),
)
const activeExportUrl = computed(() =>
  activeRun.value && activeRun.value.status !== 'RUNNING'
    ? exportUrl(activeRun.value.id)
    : '',
)

/** 结果按题号分组，同题的多个模型并排看。 */
const groupedResults = computed(() => {
  const groups = []
  const bySeq = new Map()
  for (const row of results.value) {
    let group = bySeq.get(row.seq)
    if (!group) {
      group = {
        seq: row.seq,
        question: row.question,
        reference: row.referenceAnswer,
        rows: [],
      }
      bySeq.set(row.seq, group)
      groups.push(group)
    }
    group.rows.push(row)
  }
  return groups
})

onMounted(async () => {
  await store.load()
  form.value.knowledgeBaseId = selectedKbId.value || String(knowledgeBases.value[0]?.id ?? '')
  await Promise.all([loadDatasets(), loadProfiles(), loadRuns()])
  if (runs.value.length > 0) {
    await openRun(runs.value[0])
  }
})

onBeforeUnmount(() => {
  stopPolling()
  stopAutoPolling()
})

async function loadDatasets() {
  datasets.value = await listDatasets()
}

async function loadProfiles() {
  try {
    profiles.value = await listProfiles()
    const fallback = profiles.value.find((item) => item.isDefault) ?? profiles.value[0]
    selectedProfileIds.value = fallback ? [fallback.id] : []
  } catch (e) {
    error.value = errorMessage(e, '加载模型档案失败')
  }
}

async function loadRuns() {
  runs.value = await listRuns(20)
}

function parseCases() {
  return form.value.lines
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const parts = line.split('|').map((part) => part.trim())
      return {
        question: parts[0] ?? '',
        referenceAnswer: parts[1] || null,
        chapter: parts[2] || null,
      }
    })
}

async function submitDataset() {
  if (creating.value) return
  error.value = ''
  notice.value = ''
  const cases = parseCases()
  if (!form.value.name.trim()) {
    error.value = '请填写数据集名称'
    return
  }
  if (!form.value.knowledgeBaseId) {
    error.value = '请选择知识库'
    return
  }
  if (cases.length === 0) {
    error.value = '至少填写 1 道题'
    return
  }
  creating.value = true
  try {
    const created = await createDataset({
      name: form.value.name.trim(),
      knowledgeBaseId: Number(form.value.knowledgeBaseId),
      cases,
    })
    await loadDatasets()
    selectDataset(created)
    form.value.name = ''
    form.value.lines = ''
    notice.value = `已创建「${created.name}」v${created.version}，共 ${created.caseCount} 题`
  } catch (e) {
    error.value = errorMessage(e, '创建数据集失败')
  } finally {
    creating.value = false
  }
}

function selectDataset(dataset) {
  selectedDatasetId.value = dataset.id
}

function onCsvFileChange(event) {
  const file = event.target.files?.[0] ?? null
  importFile.value = file
  if (file && !form.value.name.trim()) {
    form.value.name = file.name.replace(/\.csv$/i, '')
  }
}

async function submitImport() {
  if (importing.value) return
  error.value = ''
  notice.value = ''
  if (!importFile.value) {
    error.value = '请选择 CSV 文件'
    return
  }
  if (!form.value.knowledgeBaseId) {
    error.value = '请选择知识库'
    return
  }
  importing.value = true
  try {
    const created = await importDataset({
      file: importFile.value,
      knowledgeBaseId: Number(form.value.knowledgeBaseId),
      name: form.value.name.trim(),
    })
    await loadDatasets()
    selectDataset(created)
    form.value.name = ''
    form.value.lines = ''
    importFile.value = null
    if (importInput.value) importInput.value.value = ''
    notice.value = `已从 CSV 导入「${created.name}」v${created.version}，共 ${created.caseCount} 题`
  } catch (e) {
    error.value = errorMessage(e, '导入 CSV 失败')
  } finally {
    importing.value = false
  }
}

async function openRun(run) {
  error.value = ''
  notice.value = ''
  activeRun.value = run
  selectedDatasetId.value = run.datasetId
  stopPolling()
  stopAutoPolling()
  await loadResults(run.id)
  if (run.status === 'RUNNING') {
    startPolling()
  } else if (run.autoScoreStatus === 'RUNNING') {
    startAutoPolling()
  }
}

async function loadResults(runId) {
  try {
    const data = await listResults(runId)
    results.value = data
    const next = {}
    for (const row of data) {
      next[row.id] = {
        score: row.manualScore ?? '',
        note: row.manualNote ?? '',
      }
    }
    drafts.value = next
  } catch (e) {
    error.value = errorMessage(e, '加载评测结果失败')
  }
}

async function submitRun() {
  if (!canRun.value) return
  error.value = ''
  notice.value = ''
  loading.value = true
  try {
    const run = await startRun({
      datasetId: selectedDatasetId.value,
      profileIds: selectedProfileIds.value.map(Number),
    })
    activeRun.value = run
    results.value = []
    drafts.value = {}
    await loadRuns()
    startPolling()
  } catch (e) {
    error.value = errorMessage(e, '发起评测失败')
  } finally {
    loading.value = false
  }
}

function startPolling() {
  stopPolling()
  pollCount = 0
  pollTimer = setInterval(poll, 2000)
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function poll() {
  if (!activeRun.value) {
    stopPolling()
    return
  }
  pollCount += 1
  try {
    const run = await getRun(activeRun.value.id)
    activeRun.value = run
    runs.value = [run, ...runs.value.filter((item) => item.id !== run.id)]
    if (run.status !== 'RUNNING') {
      stopPolling()
      await loadResults(run.id)
      return
    }
    if (pollCount >= 60) {
      stopPolling()
      notice.value = '评测仍在运行，可稍后点「刷新」查看结果'
    }
  } catch (e) {
    stopPolling()
    error.value = errorMessage(e, '查询评测状态失败')
  }
}

async function triggerAutoScore() {
  if (!canAutoScore.value || autoScoring.value) return
  error.value = ''
  notice.value = ''
  try {
    const run = await autoScoreRun(activeRun.value.id)
    activeRun.value = run
    notice.value = '自动评分已开始，结果会逐题写入…'
    startAutoPolling()
  } catch (e) {
    error.value = errorMessage(e, '发起自动评分失败')
  }
}

function startAutoPolling() {
  stopAutoPolling()
  autoPollCount = 0
  autoPollTimer = setInterval(pollAutoScore, 2000)
}

function stopAutoPolling() {
  if (autoPollTimer) {
    clearInterval(autoPollTimer)
    autoPollTimer = null
  }
}

async function pollAutoScore() {
  if (!activeRun.value) {
    stopAutoPolling()
    return
  }
  autoPollCount += 1
  try {
    const run = await getRun(activeRun.value.id)
    activeRun.value = run
    runs.value = [run, ...runs.value.filter((item) => item.id !== run.id)]
    if (run.autoScoreStatus !== 'RUNNING') {
      stopAutoPolling()
      await loadResults(run.id)
      notice.value = autoNotice(run.autoScoreStatus)
      return
    }
    if (autoPollCount >= 300) {
      stopAutoPolling()
      notice.value = '自动评分仍在进行，可稍后点「刷新历史」查看'
    }
  } catch (e) {
    stopAutoPolling()
    error.value = errorMessage(e, '查询自动评分状态失败')
  }
}

function autoNotice(status) {
  return (
    {
      SUCCEEDED: '自动评分完成',
      PARTIAL: '自动评分部分失败，失败原因已写在对应题目下',
      FAILED: '自动评分失败，请检查默认档案与 API Key',
    }[status] || '自动评分已结束'
  )
}

function autoStatusLabel(status) {
  return (
    { RUNNING: '进行中', SUCCEEDED: '已完成', PARTIAL: '部分失败', FAILED: '失败' }[status] ||
    status
  )
}

function autoStatusClass(status) {
  if (status === 'RUNNING') return 'badge-parsing'
  if (status === 'SUCCEEDED') return 'badge-indexed'
  return 'badge-failed'
}

async function saveScore(row) {
  const draft = drafts.value[row.id]
  if (!draft || draft.score === '' || draft.score === null) {
    error.value = '请先选择 1–5 分'
    return
  }
  error.value = ''
  try {
    await scoreResult(row.id, {
      score: Number(draft.score),
      note: draft.note?.trim() || null,
    })
    row.manualScore = Number(draft.score)
    row.manualNote = draft.note?.trim() || null
    notice.value = `第 ${row.seq} 题「${row.profileName}」已评分`
  } catch (e) {
    error.value = errorMessage(e, '保存评分失败')
  }
}

function statusLabel(status) {
  return (
    { RUNNING: '运行中', SUCCEEDED: '全部成功', PARTIAL: '部分失败', FAILED: '失败' }[status] ||
    status
  )
}

function statusClass(status) {
  if (status === 'RUNNING') return 'badge-parsing'
  if (status === 'SUCCEEDED') return 'badge-indexed'
  return 'badge-failed'
}

function formatCost(value) {
  if (value === null || value === undefined) return '—'
  return `¥${Number(value).toFixed(4)}`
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
      <h2>评测</h2>
      <p class="subtitle">
        同一批问题、同一份检索资料发给多个模型；按题横向对比回答、token、费用与耗时。
        可人工打分，也可一键让默认档案当裁判自动评分。
      </p>
    </header>

    <p v-if="error" class="message error">{{ error }}</p>
    <p v-if="notice" class="message success">{{ notice }}</p>

    <section class="card eval-card">
      <div class="eval-layout">
        <div class="eval-column">
          <div class="section-header">
            <h3>数据集</h3>
            <button class="ghost-button" @click="loadDatasets">刷新</button>
          </div>

          <ul class="eval-list">
            <li
              v-for="dataset in datasets"
              :key="dataset.id"
              class="eval-list-item"
              :class="{ active: dataset.id === selectedDatasetId }"
              @click="selectDataset(dataset)"
            >
              <strong>{{ dataset.name }}</strong>
              <span class="hint">
                v{{ dataset.version }} · {{ dataset.knowledgeBaseName }} · {{ dataset.caseCount }} 题
              </span>
            </li>
            <li v-if="datasets.length === 0" class="hint">还没有数据集，先在下面新建。</li>
          </ul>

          <form class="field" @submit.prevent="submitDataset">
            <span class="field-label">新建数据集</span>
            <input
              v-model="form.name"
              type="text"
              maxlength="50"
              placeholder="例如：408 核心概念 10 题"
            />
            <select v-model="form.knowledgeBaseId">
              <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
                {{ kb.name }}
              </option>
            </select>
            <textarea
              v-model="form.lines"
              rows="7"
              placeholder="每行一题：问题 | 参考答案 | 章节（后两段可省略）"
            ></textarea>
            <span class="hint">至少 1 题、最多 50 题；同名再建会自动 +1 版本，历史结果仍可查。</span>
            <button class="primary-button" type="submit" :disabled="creating">
              {{ creating ? '创建中…' : '创建数据集' }}
            </button>

            <div class="eval-import">
              <label class="field">
                <span class="field-label">或从 CSV 导入（复用上面的名称与知识库）</span>
                <input
                  ref="importInput"
                  type="file"
                  accept=".csv,text/csv"
                  @change="onCsvFileChange"
                />
              </label>
              <p class="hint">
                CSV 列顺序：问题,参考答案,章节（表头可选，UTF-8 / GBK 均可，最多 50 题）。
              </p>
              <button
                class="ghost-button"
                type="button"
                :disabled="importing || !importFile"
                @click="submitImport"
              >
                {{ importing ? '导入中…' : '导入 CSV 建数据集' }}
              </button>
            </div>
          </form>
        </div>

        <div class="eval-column">
          <div class="section-header">
            <h3>运行</h3>
            <button class="ghost-button" @click="loadRuns">刷新历史</button>
          </div>
          <p class="hint">当前数据集：{{ selectedDataset?.name || '未选择' }}</p>

          <div class="eval-profiles">
            <label v-for="profile in profiles" :key="profile.id" class="eval-profile">
              <input v-model="selectedProfileIds" type="checkbox" :value="profile.id" />
              <span>{{ profile.name }}</span>
              <span class="hint">{{ profile.model }}</span>
            </label>
            <p v-if="profiles.length === 0" class="hint">
              还没有模型档案，先去「API 设置」建一个。
            </p>
          </div>

          <div class="section-header">
            <button class="primary-button" :disabled="!canRun || loading" @click="submitRun">
              {{ running ? '运行中…' : '开始评测' }}
            </button>
            <a v-if="activeExportUrl" class="ghost-button" :href="activeExportUrl">导出 CSV</a>
            <button
              v-if="activeRun && !running"
              class="ghost-button"
              :disabled="!canAutoScore || autoScoring"
              @click="triggerAutoScore"
            >
              {{ autoScoring ? '自动评分中…' : '自动评分' }}
            </button>
          </div>
          <p class="hint">
            自动评分用默认档案当裁判，逐题给 1–5 分并写理由；只写入自动评分列，不会覆盖人工评分。
          </p>

          <p v-if="activeRun" class="hint">
            轮次 #{{ activeRun.id }} · {{ activeRun.caseCount }} 题 × {{ activeRun.profileCount }} 模型
            · {{ statusLabel(activeRun.status) }} · {{ formatTime(activeRun.startedAt) }}
            <span class="badge" :class="statusClass(activeRun.status)">
              {{ statusLabel(activeRun.status) }}
            </span>
            <span
              v-if="activeRun.autoScoreStatus"
              class="badge"
              :class="autoStatusClass(activeRun.autoScoreStatus)"
            >
              自动评分：{{ autoStatusLabel(activeRun.autoScoreStatus) }}
            </span>
          </p>
          <p v-if="activeRun?.errorMessage" class="message error">{{ activeRun.errorMessage }}</p>

          <div v-if="runs.length > 1" class="eval-history">
            <span class="hint">历史轮次：</span>
            <button
              v-for="run in runs"
              :key="run.id"
              class="ghost-button"
              :class="{ active: activeRun?.id === run.id }"
              @click="openRun(run)"
            >
              #{{ run.id }} {{ statusLabel(run.status) }}
            </button>
          </div>

          <div v-for="group in groupedResults" :key="group.seq" class="eval-result-group">
            <h4>第 {{ group.seq }} 题 · {{ group.question }}</h4>
            <p v-if="group.reference" class="hint">参考答案：{{ group.reference }}</p>

            <div v-for="row in group.rows" :key="row.id" class="eval-result">
              <div class="section-header">
                <strong>{{ row.profileName }} · {{ row.model }}</strong>
                <span class="badge" :class="row.success ? 'badge-indexed' : 'badge-failed'">
                  {{ row.success ? '成功' : '失败' }}
                </span>
              </div>
              <p class="hint">
                命中资料：{{ row.grounded ? '是' : '否' }} · 引用 {{ row.citations?.length || 0 }}
                · {{ row.inputTokens }}/{{ row.outputTokens }} token · {{ formatCost(row.cost) }}
                · {{ row.latencyMs }} ms
              </p>
              <div v-if="row.autoScore != null || row.autoNote" class="eval-auto">
                <span v-if="row.autoScore != null" class="badge badge-indexed">
                  自动 {{ row.autoScore }} 分
                </span>
                <span v-if="row.autoNote" class="hint">{{ row.autoNote }}</span>
              </div>
              <details>
                <summary>回答</summary>
                <pre class="eval-answer">{{ row.answer || row.errorMessage || '（无内容）' }}</pre>
              </details>
              <div class="eval-score">
                <select v-model="drafts[row.id].score">
                  <option value="">未评分</option>
                  <option v-for="score in 5" :key="score" :value="score">{{ score }} 分</option>
                </select>
                <input
                  v-model="drafts[row.id].note"
                  type="text"
                  maxlength="200"
                  placeholder="备注（可选）"
                />
                <button class="ghost-button" @click="saveScore(row)">保存评分</button>
              </div>
            </div>
          </div>

          <p v-if="activeRun && !running && results.length === 0" class="hint">
            本轮没有结果，请查看失败原因。
          </p>
        </div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.eval-import {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px dashed var(--border);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.eval-auto {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 6px;
}
</style>
