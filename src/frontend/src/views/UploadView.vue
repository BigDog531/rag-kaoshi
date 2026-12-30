<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  deleteDocument,
  documentStatus,
  listDocuments,
  reparseDocument,
  uploadDocument,
} from '../api/documents'
import { errorMessage } from '../api/http'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const STATUS_LABELS = {
  PENDING: '排队中',
  PARSING: '解析中',
  CHUNKED: '已分块',
  INDEXED: '已入库',
  FAILED: '失败',
}
const TERMINAL_STATUSES = ['INDEXED', 'FAILED']
const POLL_INTERVAL_MS = 1000
const POLL_TIMEOUT_MS = 120_000
// 自动入库时 CHUNKED 只是中间态，给一段时间继续等 INDEXED；
// 关闭自动入库或超大文件超时后仍停在 CHUNKED，按终态收尾。
const CHUNKED_GRACE_MS = 10_000
const MAX_FILE_BYTES = 20 * 1024 * 1024

const {
  knowledgeBases,
  selectedKbId,
  loading: loadingKbs,
  load: loadKnowledgeBases,
} = useKnowledgeBaseStore()

// 多文件上传队列：每个文件独立状态（等待 / 上传中 / 成功 / 失败），
// 串行上传避免同时压满后端解析队列，单个失败不影响后面的文件，可单独重试。
const queue = ref([])
const uploading = ref(false)
let queueSeq = 0

const documents = ref([])
const loadingDocuments = ref(false)
const actionError = ref('')
const pollTimedOut = ref(false)

// documentId -> { timer, deadline, chunkedSince, documentId }
const pollers = new Map()
let pollerSeq = 0

const pendingCount = computed(
  () => queue.value.filter((item) => item.status === 'waiting' || item.status === 'failed').length,
)
const canUpload = computed(
  () => !!selectedKbId.value && pendingCount.value > 0 && !uploading.value,
)

onMounted(async () => {
  await loadKnowledgeBases()
  await loadDocuments()
})

onBeforeUnmount(stopAllPollers)

watch(selectedKbId, () => {
  stopAllPollers()
  pollTimedOut.value = false
  loadDocuments()
})

function onFileChange(event) {
  const files = Array.from(event.target.files ?? [])
  if (!files.length) return
  const existing = new Set(queue.value.map((item) => `${item.name}:${item.size}:${item.lastModified}`))
  const added = []
  for (const file of files) {
    const key = `${file.name}:${file.size}:${file.lastModified}`
    if (existing.has(key)) continue
    existing.add(key)
    const item = {
      id: ++queueSeq,
      file,
      name: file.name,
      size: file.size,
      lastModified: file.lastModified,
      status: file.size > MAX_FILE_BYTES ? 'failed' : 'waiting',
      progress: 0,
      documentId: null,
      duplicate: false,
      uploadStatus: '',
      chunkCount: undefined,
      errorMessage: '',
      error: file.size > MAX_FILE_BYTES ? '文件超过 20MB，请压缩或拆分后再上传' : '',
    }
    queue.value.push(item)
    added.push(item)
  }
  // 清空 input，允许再次选择同名文件（例如重试）
  event.target.value = ''
  return added
}

function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function statusLabel(status) {
  return STATUS_LABELS[status] ?? status
}

function statusClass(status) {
  return `badge-${String(status).toLowerCase()}`
}

function queueStatusLabel(item) {
  if (item.status === 'waiting') return '待上传'
  if (item.status === 'uploading') return item.progress < 100 ? `上传中 ${item.progress}%` : '上传完成，解析中'
  if (item.status === 'success') return '已上传'
  return '上传失败'
}

function queueStatusClass(item) {
  if (item.status === 'success') return 'badge-indexed'
  if (item.status === 'failed') return 'badge-failed'
  if (item.status === 'uploading') return 'badge-parsing'
  return 'badge-pending'
}

/** 批量上传：串行处理所有待上传和失败的文件；单个失败只标记该文件，不中断队列。 */
async function uploadAll() {
  if (!canUpload.value) return
  uploading.value = true
  actionError.value = ''
  const kbId = selectedKbId.value
  try {
    for (const item of queue.value) {
      if (selectedKbId.value !== kbId) break
      if (item.status !== 'waiting' && item.status !== 'failed') continue
      await uploadOne(item, kbId)
    }
  } finally {
    uploading.value = false
    await loadDocuments()
  }
}

async function uploadOne(item, kbId) {
  item.status = 'uploading'
  item.progress = 0
  item.error = ''
  item.errorMessage = ''
  item.documentId = null
  try {
    const body = await uploadDocument(kbId, item.file, (value) => {
      item.progress = value
    })
    item.progress = 100
    item.status = 'success'
    item.documentId = body.documentId
    item.duplicate = body.duplicate === true
    item.uploadStatus = body.status
    item.chunkCount = body.chunkCount
    item.errorMessage = body.errorMessage || ''
    if (selectedKbId.value === kbId) {
      startPolling(item.documentId, (status) => {
        item.uploadStatus = status.status
        item.chunkCount = status.chunkCount
        item.errorMessage = status.errorMessage || ''
      })
    }
  } catch (e) {
    item.status = 'failed'
    item.error = e.message || '上传失败'
  }
}

/** 失败文件单独重试：只重传这一个文件，不影响其他文件状态。 */
async function retryOne(item) {
  if (uploading.value || !selectedKbId.value || item.status === 'uploading') return
  uploading.value = true
  actionError.value = ''
  try {
    await uploadOne(item, selectedKbId.value)
    await loadDocuments()
  } finally {
    uploading.value = false
  }
}

async function upload() {
  return uploadAll()
}

function removeFromQueue(item) {
  if (item.status === 'uploading') return
  queue.value = queue.value.filter((row) => row.id !== item.id)
  if (item.documentId) stopPolling(item.documentId)
}

function clearFinished() {
  queue.value = queue.value.filter((item) => item.status === 'waiting' || item.status === 'uploading')
}

async function loadDocuments() {
  if (!selectedKbId.value) {
    documents.value = []
    return
  }
  loadingDocuments.value = true
  actionError.value = ''
  try {
    documents.value = await listDocuments(selectedKbId.value)
  } catch (e) {
    actionError.value = errorMessage(e, '加载文档失败')
  } finally {
    loadingDocuments.value = false
  }
}

/**
 * 轮询单文档状态：1 秒一次；每个被跟踪的文档独立计时，互不阻塞。
 * 文档进入终态后刷新列表并停止该文档的轮询。
 */
function startPolling(documentId, onUpdate) {
  stopPolling(documentId)
  const token = ++pollerSeq
  const state = {
    token,
    documentId,
    deadline: Date.now() + POLL_TIMEOUT_MS,
    chunkedSince: null,
    onUpdate,
  }
  pollers.set(documentId, state)

  const tick = async () => {
    const current = pollers.get(documentId)
    if (!current || current.token !== token) return
    if (Date.now() > current.deadline) {
      pollTimedOut.value = true
      pollers.delete(documentId)
      return
    }
    let terminal = false
    try {
      const status = await documentStatus(documentId)
      current.onUpdate?.(status)
      terminal = TERMINAL_STATUSES.includes(status.status)
      if (status.status === 'CHUNKED') {
        if (current.chunkedSince === null) current.chunkedSince = Date.now()
        terminal = Date.now() - current.chunkedSince >= CHUNKED_GRACE_MS
      }
      if (terminal) {
        await loadDocuments()
      }
    } catch {
      // 单次网络抖动不终止轮询
    }
    if (terminal) {
      pollers.delete(documentId)
      return
    }
    const latest = pollers.get(documentId)
    if (latest && latest.token === token) {
      latest.timer = setTimeout(tick, POLL_INTERVAL_MS)
    }
  }

  tick()
}

function stopPolling(documentId) {
  const state = pollers.get(documentId)
  if (state?.timer) clearTimeout(state.timer)
  pollers.delete(documentId)
}

function stopAllPollers() {
  for (const state of pollers.values()) {
    if (state.timer) clearTimeout(state.timer)
  }
  pollers.clear()
}

async function reparse(documentId) {
  actionError.value = ''
  pollTimedOut.value = false
  try {
    await reparseDocument(documentId)
    await loadDocuments()
    startPolling(documentId)
  } catch (e) {
    actionError.value = errorMessage(e, '重解析失败')
  }
}

async function removeDocument(document) {
  if (!window.confirm(`删除文档「${document.fileName}」及其全部分块？`)) return

  actionError.value = ''
  try {
    await deleteDocument(document.documentId)
    stopPolling(document.documentId)
    await loadDocuments()
  } catch (e) {
    actionError.value = errorMessage(e, '删除失败')
  }
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>资料上传</h2>
      <p class="subtitle">上传 PDF / Word / PPT / Markdown / TXT 资料到指定知识库，解析入库后即可基于资料问答。</p>
    </header>

    <section class="card">
      <label class="field">
        <span class="field-label">目标知识库</span>
        <select v-model="selectedKbId" :disabled="loadingKbs || uploading">
          <option v-if="loadingKbs" value="">加载中…</option>
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
      </label>

      <label class="field file-field">
        <span class="field-label">选择文件（可多选）</span>
        <input
          type="file"
          multiple
          accept=".pdf,.docx,.pptx,.md,.txt"
          :disabled="uploading"
          @change="onFileChange"
        />
        <span class="hint">
          支持 .pdf / .docx / .pptx / .md / .txt，单文件不超过 20MB；可一次选择多个文件，逐个上传互不阻塞；暂不解析图片与公式
        </span>
      </label>

      <div class="upload-actions">
        <button class="primary-button" :disabled="!canUpload" @click="uploadAll">
          {{ uploading ? '上传中…' : `上传（${pendingCount} 个待上传）` }}
        </button>
        <button
          v-if="queue.some((item) => item.status === 'success')"
          class="ghost-button"
          type="button"
          :disabled="uploading"
          @click="clearFinished"
        >
          清除已完成
        </button>
      </div>

      <ul v-if="queue.length" class="upload-queue">
        <li v-for="item in queue" :key="item.id" class="upload-queue-item">
          <div class="upload-queue-main">
            <span class="document-name">{{ item.name }}</span>
            <span class="hint">{{ formatSize(item.size) }}</span>
            <span class="badge" :class="queueStatusClass(item)">{{ queueStatusLabel(item) }}</span>
            <span v-if="item.documentId" class="hint">documentId = {{ item.documentId }}</span>
            <span v-if="item.duplicate" class="hint">同库已有同内容文档，已复用</span>
          </div>
          <div v-if="item.status === 'uploading'" class="progress">
            <div class="progress-bar" :style="{ width: `${item.progress}%` }"></div>
            <span class="progress-text">{{ item.progress }}%</span>
          </div>
          <p v-if="item.documentId && item.uploadStatus" class="hint">
            解析状态：
            <span class="badge" :class="statusClass(item.uploadStatus)">{{ statusLabel(item.uploadStatus) }}</span>
            <span v-if="item.chunkCount !== undefined"> ｜ 文本块 {{ item.chunkCount }}</span>
            <span v-if="item.errorMessage"> ｜ {{ item.errorMessage }}</span>
          </p>
          <p v-if="item.error" class="message error">{{ item.error }}</p>
          <div v-if="item.status === 'failed' || item.status === 'success'" class="upload-queue-actions">
            <button
              v-if="item.status === 'failed'"
              class="ghost-button"
              type="button"
              :disabled="uploading"
              @click="retryOne(item)"
            >
              重试
            </button>
            <button
              class="ghost-button"
              type="button"
              :disabled="item.status === 'uploading'"
              @click="removeFromQueue(item)"
            >
              移除
            </button>
          </div>
        </li>
      </ul>
    </section>

    <section class="card">
      <div class="section-header">
        <h3>文档列表</h3>
        <button class="ghost-button" :disabled="loadingDocuments" @click="loadDocuments">
          刷新
        </button>
      </div>

      <p v-if="loadingDocuments" class="hint">加载中…</p>
      <p v-else-if="documents.length === 0" class="hint">当前知识库还没有文档。</p>
      <ul v-else class="document-list">
        <li v-for="doc in documents" :key="doc.documentId" class="document-item">
          <div class="document-main">
            <span class="document-name">{{ doc.fileName }}</span>
            <span class="badge" :class="statusClass(doc.status)">{{ statusLabel(doc.status) }}</span>
            <span class="hint">分块 {{ doc.chunkCount }}</span>
          </div>
          <p v-if="doc.errorMessage" class="document-error">{{ doc.errorMessage }}</p>
          <div class="document-actions">
            <button
              class="ghost-button"
              :disabled="doc.status === 'PARSING'"
              @click="reparse(doc.documentId)"
            >
              重解析
            </button>
            <button class="danger-button" @click="removeDocument(doc)">删除</button>
          </div>
        </li>
      </ul>

      <p v-if="actionError" class="message error">{{ actionError }}</p>
      <p v-if="pollTimedOut" class="hint">
        已等待 2 分钟仍未完成，解析可能还在后台进行（大文件会更慢）；点「刷新」查看最新进度。
      </p>
    </section>
  </main>
</template>

<style scoped>
.upload-actions {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
}

.upload-queue {
  list-style: none;
  margin: 14px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.upload-queue-item {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 10px 12px;
  background: var(--surface-2);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.upload-queue-main {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.upload-queue-actions {
  display: flex;
  gap: 8px;
}
</style>
