<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import { errorMessage } from '../api/http'
import {
  deleteAllExamPoints,
  deleteExamPoint,
  importExamPoints,
  listExamPoints,
} from '../api/examPoints'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const TYPE_LABELS = {
  SINGLE_CHOICE: '单选',
  COMPREHENSIVE: '综合',
  CALCULATION: '计算',
}
const IMPORTANCE_BADGE = {
  KEY: 'badge-pending',
  MASTER: 'badge-chunked',
  KNOW: 'badge-muted',
}
const TEMPLATE_CSV = [
  '章节路径,考点,重要度,题型',
  '408 计算机网络 · 网络层 > 13. 路由算法与路由协议 > 13.8 RIP 的规定,RIP 的距离向量更新,重点,单选/计算',
  '408 计算机网络 · 网络层 > 9. 地址解析协议 ARP,ARP 工作过程,掌握,单选',
].join('\n')

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading: kbLoading, error: kbError } = store

const points = ref([])
const loading = ref(false)
const loadError = ref('')
const file = ref(null)
const fileInput = ref(null)
const importing = ref(false)
const importError = ref('')
const importResult = ref(null)
const actionError = ref('')
const notice = ref('')

const kbId = computed(() => {
  const value = Number(selectedKbId.value)
  return Number.isFinite(value) && value > 0 ? value : null
})

const counts = computed(() => {
  const result = { KEY: 0, MASTER: 0, KNOW: 0 }
  for (const point of points.value) {
    if (point.importance in result) result[point.importance] += 1
  }
  return result
})

watch(kbId, () => {
  importResult.value = null
  actionError.value = ''
  notice.value = ''
  load()
})

onMounted(async () => {
  await store.load()
  await load()
})

async function load() {
  if (!kbId.value) {
    points.value = []
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    points.value = await listExamPoints(kbId.value)
  } catch (e) {
    loadError.value = errorMessage(e, '加载考点失败')
  } finally {
    loading.value = false
  }
}

function onFileChange(event) {
  file.value = event.target.files?.[0] ?? null
  importResult.value = null
  importError.value = ''
}

async function submitImport() {
  if (!file.value || !kbId.value || importing.value) return
  importing.value = true
  importResult.value = null
  importError.value = ''
  notice.value = ''
  try {
    importResult.value = await importExamPoints(kbId.value, file.value)
    file.value = null
    if (fileInput.value) fileInput.value.value = ''
    await load()
  } catch (e) {
    importError.value = errorMessage(e, '导入考点失败')
  } finally {
    importing.value = false
  }
}

async function removePoint(point) {
  if (!window.confirm(`删除考点「${point.pointName}」？`)) return
  actionError.value = ''
  notice.value = ''
  try {
    await deleteExamPoint(point.id)
    points.value = points.value.filter((item) => item.id !== point.id)
    notice.value = `已删除考点「${point.pointName}」`
  } catch (e) {
    actionError.value = errorMessage(e, '删除考点失败')
  }
}

async function clearAll() {
  if (!kbId.value) return
  const ok = window.confirm('清空当前知识库的全部考点？只删除重要度记录，不影响资料与题目。')
  if (!ok) return
  actionError.value = ''
  notice.value = ''
  try {
    const removed = await deleteAllExamPoints(kbId.value)
    points.value = []
    notice.value = `已清空 ${removed} 条考点`
  } catch (e) {
    actionError.value = errorMessage(e, '清空考点失败')
  }
}

function downloadTemplate() {
  const blob = new Blob(['\uFEFF' + TEMPLATE_CSV], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = '考点模板.csv'
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

function typeLabels(point) {
  return (point.questionTypes ?? [])
    .map((type) => TYPE_LABELS[type] ?? type)
    .join(' / ')
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>考点</h2>
      <p class="subtitle">
        把老师划的「了解 / 掌握 / 重点」录成结构化字段。出题会优先练重点与掌握级考点，「了解」不主动出题。
      </p>
    </header>

    <section class="card">
      <div class="section-header">
        <h3>当前知识库</h3>
        <button class="ghost-button" :disabled="loading" @click="load">刷新</button>
      </div>
      <label class="field">
        <span class="field-label">知识库</span>
        <select :value="selectedKbId" @change="store.select($event.target.value)">
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
      </label>
      <p v-if="kbLoading" class="hint">加载知识库…</p>
      <p v-else-if="!knowledgeBases.length" class="hint">
        还没有知识库，先到「知识库」页新建并上传资料。
      </p>
      <p v-if="kbError" class="message error">{{ kbError }}</p>

      <div class="usage-stats">
        <div class="usage-stat">
          <span class="usage-stat-label">重点</span>
          <strong class="usage-stat-value">{{ counts.KEY }}</strong>
        </div>
        <div class="usage-stat">
          <span class="usage-stat-label">掌握</span>
          <strong class="usage-stat-value">{{ counts.MASTER }}</strong>
        </div>
        <div class="usage-stat">
          <span class="usage-stat-label">了解</span>
          <strong class="usage-stat-value">{{ counts.KNOW }}</strong>
        </div>
      </div>
    </section>

    <section class="card">
      <h3>导入考点 CSV</h3>
      <p class="hint">
        列顺序固定为「章节路径, 考点, 重要度, 题型」，第一行表头可选。重要度填
        了解 / 掌握 / 重点；题型填 单选 / 综合 / 计算，可多选（如「单选/计算」）。
        同一章节下同名考点重复导入会覆盖更新，不会产生重复行。
      </p>
      <div class="exam-actions">
        <button class="ghost-button" type="button" @click="downloadTemplate">下载模板</button>
      </div>
      <label class="field file-field">
        <span class="field-label">CSV 文件（≤1MB，≤500 条）</span>
        <input
          ref="fileInput"
          type="file"
          accept=".csv,text/csv"
          :disabled="importing || !kbId"
          @change="onFileChange"
        />
      </label>
      <button
        class="primary-button"
        :disabled="!file || !kbId || importing"
        @click="submitImport"
      >
        {{ importing ? '导入中…' : '导入' }}
      </button>

      <p v-if="importError" class="message error">{{ importError }}</p>
      <div v-if="importResult" class="message success">
        <p>
          导入完成：新增 {{ importResult.imported }} 条，覆盖更新 {{ importResult.updated }} 条。
        </p>
        <div v-if="importResult.unmatchedChapters?.length">
          <p class="hint">
            以下章节路径没有对上已入库资料的标题路径（考点仍已保存；若资料还没上传，可忽略）：
          </p>
          <ul>
            <li v-for="chapter in importResult.unmatchedChapters" :key="chapter">{{ chapter }}</li>
          </ul>
        </div>
      </div>
    </section>

    <section class="card">
      <div class="section-header">
        <h3>考点清单</h3>
        <button
          v-if="points.length"
          class="danger-button"
          type="button"
          @click="clearAll"
        >
          清空本库考点
        </button>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="loadError" class="message error">{{ loadError }}</p>
      <p v-else-if="!kbId" class="hint">请先选择知识库。</p>
      <p v-else-if="!points.length" class="hint">
        这个库还没有考点。先导入 CSV，出题时会优先围绕重点考点出题。
      </p>
      <div v-else class="table-scroll">
        <table class="user-table">
          <thead>
            <tr>
              <th>重要度</th>
              <th>考点</th>
              <th>章节路径</th>
              <th>题型</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="point in points" :key="point.id">
              <td>
                <span class="badge" :class="IMPORTANCE_BADGE[point.importance] ?? 'badge-muted'">
                  {{ point.importanceLabel }}
                </span>
              </td>
              <td>{{ point.pointName }}</td>
              <td class="hint">{{ point.chapterPath }}</td>
              <td>{{ typeLabels(point) }}</td>
              <td>
                <button class="ghost-button" type="button" @click="removePoint(point)">删除</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <p v-if="actionError" class="message error">{{ actionError }}</p>
      <p v-if="notice" class="message success">{{ notice }}</p>
    </section>
  </main>
</template>

<style scoped>
.exam-actions {
  display: flex;
  gap: 8px;
  margin: 8px 0 4px;
}
</style>
