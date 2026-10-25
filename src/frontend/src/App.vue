<script setup>
import { computed, onMounted, ref } from 'vue'

const knowledgeBases = ref([])
const selectedKbId = ref('')
const selectedFile = ref(null)
const loadingKbs = ref(true)
const uploading = ref(false)
const progress = ref(0)
const result = ref(null)
const error = ref('')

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
          该文件已存在，复用已有文档（未重复占用存储）
        </p>
        <p v-else>上传成功，文档编号 documentId = <strong>{{ result.documentId }}</strong></p>
        <p class="detail">
          文件名：{{ result.fileName }} ｜ 状态：{{ result.status }} ｜
          大小：{{ formatSize(result.size) }}
        </p>
      </div>
    </section>
  </main>
</template>

<style scoped>
.page {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 24px;
  padding: 48px 24px;
  box-sizing: border-box;
  text-align: left;
}

.page-header h1 {
  margin: 0 0 8px;
  font-size: 36px;
}

.subtitle {
  color: var(--text);
}

.card {
  border: 1px solid var(--border);
  border-radius: 12px;
  padding: 24px;
  background: var(--social-bg);
  display: flex;
  flex-direction: column;
  gap: 20px;
  max-width: 560px;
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
</style>
