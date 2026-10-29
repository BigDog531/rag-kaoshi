<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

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

const knowledgeBases = ref([])
const selectedKbId = ref('')
const selectedFile = ref(null)
const loadingKbs = ref(true)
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
  try {
    const response = await fetch('/api/knowledge-bases')
    if (!response.ok) {
      throw new Error(`加载知识库失败（HTTP ${response.status}）`)
    }
    knowledgeBases.value = await response.json()
    if (knowledgeBases.value.length > 0) {
      selectedKbId.value = String(knowledgeBases.value[0].id)
    }
  } catch (e) {
    error.value = e.message
  } finally {
    loadingKbs.value = false
  }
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

function upload() {
  if (!canUpload.value) return

  uploading.value = true
  progress.value = 0
  result.value = null
  error.value = ''

  const xhr = new XMLHttpRequest()
  xhr.open('POST', `/api/knowledge-bases/${selectedKbId.value}/documents`)
  xhr.responseType = 'json'

  // fetch 拿不到上传进度，这里用 XHR 的 upload.onprogress
  xhr.upload.onprogress = (event) => {
    if (event.lengthComputable) {
      progress.value = Math.round((event.loaded / event.total) * 100)
    }
  }

  xhr.onload = () => {
    uploading.value = false
    // 201 = 新文档；200 = 同一知识库内已有相同内容，后端复用已有文档
    if (xhr.status === 201 || xhr.status === 200) {
      progress.value = 100
      result.value = xhr.response
      loadDocuments()
      startPolling(xhr.response.documentId)
    } else {
      error.value =
        xhr.response?.message || xhr.response?.error || `上传失败（HTTP ${xhr.status}）`
    }
  }

  xhr.onerror = () => {
    uploading.value = false
    error.value = '网络错误：请确认后端已在 8080 端口启动'
  }

  const formData = new FormData()
  formData.append('file', selectedFile.value)
  xhr.send(formData)
}

async function loadDocuments() {
  if (!selectedKbId.value) {
    documents.value = []
    return
  }
  loadingDocuments.value = true
  actionError.value = ''
  try {
    const response = await fetch(`/api/knowledge-bases/${selectedKbId.value}/documents`)
    if (!response.ok) {
      throw new Error(`加载文档失败（HTTP ${response.status}）`)
    }
    documents.value = await response.json()
  } catch (e) {
    actionError.value = e.message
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
      const response = await fetch(`/api/documents/${documentId}`)
      if (response.ok) {
        const status = await response.json()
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
    const response = await fetch(`/api/documents/${documentId}/reparse`, { method: 'POST' })
    if (response.status === 202) {
      await response.text()
      const document = documents.value.find((item) => item.documentId === documentId)
      if (document) trackDocument(document)
      startPolling(documentId)
      return
    }
    const body = await response.json().catch(() => ({}))
    actionError.value = body.message || `重解析失败（HTTP ${response.status}）`
  } catch {
    actionError.value = '网络错误：无法连接后端'
  }
}

async function removeDocument(document) {
  if (!window.confirm(`删除文档「${document.fileName}」及其全部分块？`)) return

  actionError.value = ''
  try {
    const response = await fetch(`/api/documents/${document.documentId}`, { method: 'DELETE' })
    if (response.status !== 204) {
      const body = await response.json().catch(() => ({}))
      actionError.value = body.message || `删除失败（HTTP ${response.status}）`
      return
    }
    await response.text()
    if (activeDocumentId.value === document.documentId) {
      stopPolling()
    }
    if (result.value?.documentId === document.documentId) {
      result.value = null
    }
    await loadDocuments()
  } catch {
    actionError.value = '网络错误：无法连接后端'
  }
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h1>考研知识库</h1>
      <p class="subtitle">上传 PDF / Markdown / TXT 资料到指定知识库，后续即可基于资料问答。</p>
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
        <input
          type="file"
          accept=".pdf,.md,.txt"
          :disabled="uploading"
          @change="onFileChange"
        />
        <span v-if="selectedFile" class="hint">
          {{ selectedFile.name }}（{{ formatSize(selectedFile.size) }}）
        </span>
        <span v-else class="hint">支持 .pdf / .md / .txt，单文件不超过 20MB</span>
      </label>

      <button class="upload-button" :disabled="!canUpload" @click="upload">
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
      <div class="documents-header">
        <h2>文档列表</h2>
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
.page {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-start;
  gap: 24px;
  padding: 48px 24px;
  box-sizing: border-box;
  text-align: left;
}

.page-header {
  width: 100%;
  max-width: 720px;
}

.page-header h1 {
  margin: 0 0 8px;
  font-size: 36px;
}

.subtitle {
  color: var(--text);
}

.card {
  width: 100%;
  max-width: 720px;
  box-sizing: border-box;
  border: 1px solid var(--border);
  border-radius: 12px;
  padding: 24px;
  background: var(--social-bg);
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.field-label {
  font-weight: 600;
  color: var(--text-h);
}

select,
input[type='file'] {
  font: inherit;
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: 6px;
  background: var(--bg);
  color: var(--text-h);
}

.hint {
  font-size: 14px;
  color: var(--text);
}

.upload-button {
  font: inherit;
  font-weight: 600;
  padding: 10px 16px;
  border: none;
  border-radius: 6px;
  color: #fff;
  background: var(--accent);
  cursor: pointer;
}

.upload-button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.progress {
  position: relative;
  height: 20px;
  border-radius: 10px;
  background: var(--code-bg);
  overflow: hidden;
}

.progress-bar {
  height: 100%;
  background: var(--accent-bg);
  border-right: 2px solid var(--accent);
  transition: width 0.2s ease;
}

.progress-text {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--text-h);
}

.message {
  margin: 0;
  padding: 12px 14px;
  border-radius: 8px;
  border: 1px solid var(--border);
}

.message.error {
  color: #b42318;
  background: #fef3f2;
  border-color: #fecdca;
}

.message.success {
  color: #027a48;
  background: #ecfdf3;
  border-color: #abefc6;
}

.message.success p {
  margin: 0;
}

.detail {
  margin-top: 6px;
  font-size: 14px;
}

.result-error,
.document-error {
  margin: 6px 0 0;
  font-size: 14px;
  color: #b42318;
}

.documents-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.documents-header h2 {
  margin: 0;
  font-size: 20px;
}

.document-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.document-item {
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 12px 14px;
  background: var(--bg);
}

.document-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.document-name {
  font-weight: 600;
  color: var(--text-h);
  word-break: break-all;
}

.document-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

.badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  border: 1px solid transparent;
}

.badge-pending {
  color: #475467;
  background: #f2f4f7;
  border-color: #d0d5dd;
}

.badge-parsing {
  color: #175cd3;
  background: #eff8ff;
  border-color: #b2ddff;
}

.badge-chunked {
  color: #027a48;
  background: #ecfdf3;
  border-color: #abefc6;
}

.badge-indexed {
  color: #5925dc;
  background: #f4f3ff;
  border-color: #d9d6fe;
}

.badge-failed {
  color: #b42318;
  background: #fef3f2;
  border-color: #fecdca;
}

.ghost-button,
.danger-button {
  font: inherit;
  font-size: 14px;
  padding: 6px 12px;
  border-radius: 6px;
  cursor: pointer;
  background: var(--bg);
  border: 1px solid var(--border);
  color: var(--text-h);
}

.ghost-button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.danger-button {
  color: #b42318;
  border-color: #fecdca;
}
</style>
