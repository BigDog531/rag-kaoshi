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

const {
  knowledgeBases,
  selectedKbId,
  loading: loadingKbs,
  load: loadKnowledgeBases,
} = useKnowledgeBaseStore()

const selectedFile = ref(null)
const uploading = ref(false)
const progress = ref(0)
const result = ref(null)
const error = ref('')

const documents = ref([])
const loadingDocuments = ref(false)
const actionError = ref('')
const pollTimedOut = ref(false)
const activeDocumentId = ref(null)

let pollTimer = null

const canUpload = computed(
  () => !!selectedKbId.value && !!selectedFile.value && !uploading.value,
)

onMounted(async () => {
  await loadKnowledgeBases()
  await loadDocuments()
})

onBeforeUnmount(stopPolling)

watch(selectedKbId, () => {
  stopPolling()
  result.value = null
  pollTimedOut.value = false
  loadDocuments()
})

function onFileChange(event) {
  selectedFile.value = event.target.files[0] ?? null
  result.value = null
  error.value = ''
  progress.value = 0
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

async function upload() {
  if (!canUpload.value) return

  uploading.value = true
  progress.value = 0
  result.value = null
  error.value = ''

  try {
    const body = await uploadDocument(selectedKbId.value, selectedFile.value, (value) => {
      progress.value = value
    })
    progress.value = 100
    result.value = body
    await loadDocuments()
    startPolling(body.documentId)
  } catch (e) {
    error.value = e.message || '上传失败'
    if (String(error.value).includes('口令')) {
      error.value = '写入口令缺失或错误：请在页面顶部填写口令后重试'
    }
  } finally {
    uploading.value = false
  }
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

/** 轮询单文档状态：1 秒一次、串行执行，进入终态或超时后停止。 */
function startPolling(documentId) {
  stopPolling()
  activeDocumentId.value = documentId
  pollTimedOut.value = false
  const deadline = Date.now() + POLL_TIMEOUT_MS
  let chunkedSince = null

  const tick = async () => {
    if (activeDocumentId.value !== documentId) return
    if (Date.now() > deadline) {
      pollTimedOut.value = true
      activeDocumentId.value = null
      return
    }

    let terminal = false
    try {
      const status = await documentStatus(documentId)
      result.value = {
        ...(result.value ?? {}),
        documentId,
        fileName: status.fileName,
        status: status.status,
        chunkCount: status.chunkCount,
        errorMessage: status.errorMessage,
      }
      terminal = TERMINAL_STATUSES.includes(status.status)
      if (status.status === 'CHUNKED') {
        if (chunkedSince === null) chunkedSince = Date.now()
        terminal = Date.now() - chunkedSince >= CHUNKED_GRACE_MS
      }
      if (terminal) {
        await loadDocuments()
      }
    } catch {
      // 单次网络抖动不终止轮询
    }

    if (terminal) {
      activeDocumentId.value = null
      return
    }
    if (activeDocumentId.value === documentId) {
      pollTimer = setTimeout(tick, POLL_INTERVAL_MS)
    }
  }

  tick()
}

function stopPolling() {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  activeDocumentId.value = null
}

function trackDocument(document) {
  result.value = {
    documentId: document.documentId,
    fileName: document.fileName,
    status: document.status,
    chunkCount: document.chunkCount,
    errorMessage: document.errorMessage,
  }
}

async function reparse(documentId) {
  actionError.value = ''
  pollTimedOut.value = false
  try {
    await reparseDocument(documentId)
    const document = documents.value.find((item) => item.documentId === documentId)
    if (document) trackDocument(document)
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
    if (activeDocumentId.value === document.documentId) {
      stopPolling()
    }
    if (result.value?.documentId === document.documentId) {
      result.value = null
    }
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
      <p class="subtitle">上传 PDF / Markdown / TXT 资料到指定知识库，解析入库后即可基于资料问答。</p>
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

      <label class="field">
        <span class="field-label">选择文件</span>
        <input type="file" accept=".pdf,.md,.txt" :disabled="uploading" @change="onFileChange" />
        <span v-if="selectedFile" class="hint">
          {{ selectedFile.name }}（{{ formatSize(selectedFile.size) }}）
        </span>
        <span v-else class="hint">支持 .pdf / .md / .txt，单文件不超过 20MB</span>
      </label>

      <button class="primary-button" :disabled="!canUpload" @click="upload">
        {{ uploading ? '上传中…' : '上传' }}
      </button>

      <div v-if="uploading || progress > 0" class="progress">
        <div class="progress-bar" :style="{ width: `${progress}%` }"></div>
        <span class="progress-text">{{ progress }}%</span>
      </div>

      <p v-if="error" class="message error">{{ error }}</p>

      <div v-if="result" class="message success">
        <p v-if="result.duplicate">
          该文件已存在，复用已有文档 documentId = <strong>{{ result.documentId }}</strong>（未重复占用存储）
        </p>
        <p v-else>上传成功，文档编号 documentId = <strong>{{ result.documentId }}</strong></p>
        <p class="detail">
          文件名：{{ result.fileName }} ｜ 状态：
          <span class="badge" :class="statusClass(result.status)">{{ statusLabel(result.status) }}</span>
          <span v-if="result.size"> ｜ 大小：{{ formatSize(result.size) }}</span>
        </p>
        <p v-if="result.chunkCount !== undefined" class="detail">
          已生成文本块：{{ result.chunkCount }} 块
        </p>
        <p v-if="result.errorMessage" class="result-error">{{ result.errorMessage }}</p>
      </div>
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
