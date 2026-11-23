<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import { errorMessage } from '../api/http'
import {
  createKnowledgeBase,
  deleteKnowledgeBase,
  exportKnowledgeBase,
  importKnowledgeBase,
  updateKnowledgeBase,
} from '../api/knowledgeBases'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading, error: loadError } = store

const name = ref('')
const description = ref('')
const creating = ref(false)
const formError = ref('')
const created = ref(null)

const editingId = ref(null)
const editName = ref('')
const editDescription = ref('')
const saving = ref(false)
const actionError = ref('')
const notice = ref('')

const exportingId = ref(null)
const importKbId = ref('')
const importFile = ref(null)
const importInput = ref(null)
const importing = ref(false)
const importProgress = ref(0)
const importResult = ref(null)
const importError = ref('')

// 目标库默认跟随当前选中的库；列表变化后保证导入目标仍然有效
watch(
  knowledgeBases,
  (list) => {
    if (!list.length) {
      importKbId.value = ''
      return
    }
    if (list.some((kb) => kb.id === importKbId.value)) return
    const current = list.find((kb) => String(kb.id) === selectedKbId.value)
    importKbId.value = current ? current.id : list[0].id
  },
  { immediate: true },
)

onMounted(() => {
  store.load()
  document.addEventListener('click', onDocumentClick)
})
onBeforeUnmount(() => document.removeEventListener('click', onDocumentClick))

async function submit() {
  const trimmed = name.value.trim()
  if (!trimmed || creating.value) return

  creating.value = true
  formError.value = ''
  created.value = null
  notice.value = ''
  try {
    const kb = await createKnowledgeBase(trimmed, description.value.trim() || null)
    created.value = kb
    name.value = ''
    description.value = ''
    // 强制刷新列表（load 内部有 loaded 守卫），并把新库设为当前库
    await store.load(true)
    store.select(kb.id)
  } catch (e) {
    formError.value = errorMessage(e, '新建知识库失败')
  } finally {
    creating.value = false
  }
}

function startEdit(kb) {
  closeMenus()
  editingId.value = kb.id
  editName.value = kb.name
  editDescription.value = kb.description ?? ''
  // 收掉上一次「创建成功」的提示，避免和「已保存」同时挂在页面上
  created.value = null
  actionError.value = ''
  notice.value = ''
}

function cancelEdit() {
  editingId.value = null
}

async function saveEdit(kb) {
  const trimmed = editName.value.trim()
  if (!trimmed || saving.value) return
  saving.value = true
  actionError.value = ''
  try {
    const updated = await updateKnowledgeBase(kb.id, trimmed, editDescription.value.trim() || null)
    editingId.value = null
    notice.value = `已保存：${updated.name}`
    await store.load(true)
  } catch (e) {
    actionError.value = errorMessage(e, '保存知识库失败')
  } finally {
    saving.value = false
  }
}

async function removeKb(kb) {
  closeMenus()
  const ok = window.confirm(
    `确认删除知识库「${kb.name}」？\n\n该库的全部文档、分块和会话历史会一起删除，且无法恢复。`,
  )
  if (!ok) return
  created.value = null
  actionError.value = ''
  notice.value = ''
  try {
    await deleteKnowledgeBase(kb.id)
    if (editingId.value === kb.id) editingId.value = null
    notice.value = `已删除知识库「${kb.name}」及其全部资料与会话`
    await store.load(true)
  } catch (e) {
    actionError.value = errorMessage(e, '删除知识库失败')
  }
}

function backupFileName(kb) {
  const now = new Date()
  const pad = (n) => String(n).padStart(2, '0')
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}`
  const safeName = String(kb.name).replace(/[\\/:*?"<>|]/g, '_')
  return `${safeName}-备份-${stamp}.zip`
}

async function downloadBackup(kb) {
  closeMenus()
  if (exportingId.value !== null) return
  exportingId.value = kb.id
  actionError.value = ''
  notice.value = ''
  try {
    const blob = await exportKnowledgeBase(kb.id)
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = backupFileName(kb)
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(url)
    notice.value = `已导出「${kb.name}」备份`
  } catch (e) {
    actionError.value = errorMessage(e, '导出备份失败')
  } finally {
    exportingId.value = null
  }
}

function onImportFileChange(event) {
  importFile.value = event.target.files?.[0] ?? null
  importResult.value = null
  importError.value = ''
}

function closeMenus(except) {
  document.querySelectorAll('details.row-menu[open]').forEach((item) => {
    if (item !== except) item.open = false
  })
}

// summary 的 click 先于 details 默认展开执行：只关掉其他菜单，当前菜单交给浏览器切换
function onSummaryClick(event) {
  closeMenus(event.currentTarget.closest('details.row-menu'))
}

function onDocumentClick(event) {
  if (!event.target.closest?.('.row-menu')) closeMenus()
}

async function submitImport() {
  if (!importFile.value || !importKbId.value || importing.value) return
  importing.value = true
  importProgress.value = 0
  importResult.value = null
  importError.value = ''
  try {
    importResult.value = await importKnowledgeBase(
      importKbId.value,
      importFile.value,
      (progress) => {
        importProgress.value = progress
      },
    )
    importFile.value = null
    if (importInput.value) importInput.value.value = ''
    await store.load(true)
  } catch (e) {
    importError.value = errorMessage(e, '导入备份失败')
  } finally {
    importing.value = false
  }
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>知识库</h2>
      <p class="subtitle">每个知识库独立存资料、独立检索，问答时不会串味。</p>
    </header>

    <section class="card">
      <div class="section-header">
        <h3>全部知识库</h3>
        <button class="ghost-button" :disabled="loading" @click="store.load(true)">刷新</button>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="knowledgeBases.length === 0" class="hint">还没有知识库，先在下方新建一个。</p>
      <ul v-else class="kb-list">
        <li
          v-for="kb in knowledgeBases"
          :key="kb.id"
          class="kb-item"
          :class="{ active: String(kb.id) === selectedKbId }"
          @click="store.select(kb.id)"
        >
          <template v-if="editingId === kb.id">
            <div class="kb-edit">
              <input v-model="editName" type="text" maxlength="100" placeholder="知识库名称" />
              <input v-model="editDescription" type="text" maxlength="1000" placeholder="描述（可选）" />
              <div class="kb-actions">
                <button class="primary-button" :disabled="!editName.trim() || saving" @click.stop="saveEdit(kb)">
                  {{ saving ? '保存中…' : '保存' }}
                </button>
                <button class="ghost-button" :disabled="saving" @click.stop="cancelEdit">取消</button>
              </div>
            </div>
          </template>
          <template v-else>
            <div>
              <p class="kb-name">{{ kb.name }}</p>
              <p class="hint">{{ kb.description || '暂无描述' }}</p>
            </div>
            <div class="kb-side">
              <span v-if="String(kb.id) === selectedKbId" class="badge badge-indexed">当前使用</span>
              <details class="row-menu" @click.stop>
                <summary title="更多操作" aria-label="更多操作" @click="onSummaryClick">
                  <AppIcon name="more" />
                </summary>
                <div class="row-menu-panel">
                  <button class="ghost-button" :disabled="exportingId === kb.id" @click.stop="downloadBackup(kb)">
                    {{ exportingId === kb.id ? '导出中…' : '导出备份' }}
                  </button>
                  <button class="ghost-button" @click.stop="startEdit(kb)">编辑</button>
                  <button class="danger-button" @click.stop="removeKb(kb)">删除</button>
                </div>
              </details>
            </div>
          </template>
        </li>
      </ul>

      <p v-if="loadError" class="message error">{{ loadError }}</p>
      <p v-if="actionError" class="message error">{{ actionError }}</p>
      <p v-if="notice" class="message success">{{ notice }}</p>
    </section>

    <section class="card">
      <h3>新建知识库</h3>
      <label class="field">
        <span class="field-label">名称</span>
        <input v-model="name" type="text" maxlength="100" placeholder="例如：考研数学" />
      </label>
      <label class="field">
        <span class="field-label">描述（可选）</span>
        <input v-model="description" type="text" maxlength="1000" placeholder="这个库放什么资料" />
      </label>
      <button class="primary-button" :disabled="!name.trim() || creating" @click="submit">
        {{ creating ? '创建中…' : '创建' }}
      </button>

      <p v-if="formError" class="message error">{{ formError }}</p>
      <div v-if="created" class="message success">
        <p>创建成功：{{ created.name }}（id = {{ created.id }}），已切换为当前知识库。</p>
      </div>
    </section>

    <section class="card">
      <h3>导入备份</h3>
      <p class="hint">
        选择目标知识库和之前导出的 .zip 备份包。同库里内容相同的文件会自动跳过，其余文件重新解析并建立索引。
        单个备份包上限 200MB；超过请先在本地拆分成多个 zip 再导入。
      </p>
      <label class="field">
        <span class="field-label">目标知识库</span>
        <select v-model="importKbId" :disabled="importing || knowledgeBases.length === 0">
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="kb.id">
            {{ kb.name }}（id = {{ kb.id }}）
          </option>
        </select>
      </label>
      <label class="field file-field">
        <span class="field-label">备份包（.zip）</span>
        <input
          ref="importInput"
          type="file"
          accept=".zip"
          :disabled="importing"
          @change="onImportFileChange"
        />
      </label>
      <button
        class="primary-button"
        :disabled="!importFile || !importKbId || importing"
        @click="submitImport"
      >
        {{ importing ? (importProgress ? `导入中… ${importProgress}%` : '导入中…') : '导入' }}
      </button>

      <p v-if="!knowledgeBases.length" class="hint">还没有知识库，请先在上方新建一个。</p>
      <p v-if="importing && importProgress" class="hint">
        正在上传：{{ importProgress }}%（上传完成后还需校验与落盘）
      </p>
      <p v-if="importError" class="message error">{{ importError }}</p>
      <div v-if="importResult" class="message success">
        <p>
          导入完成：新增 {{ importResult.imported }} 份，已存在跳过 {{ importResult.skipped }} 份，失败
          {{ importResult.failed }} 份。
        </p>
        <ul v-if="importResult.failures?.length">
          <li v-for="(failure, index) in importResult.failures" :key="index">
            {{ failure.fileName }}：{{ failure.reason }}
          </li>
        </ul>
        <p class="hint">导入的文档正在后台解析与建索引，可到「资料上传」页查看进度。</p>
      </div>
    </section>
  </main>
</template>
