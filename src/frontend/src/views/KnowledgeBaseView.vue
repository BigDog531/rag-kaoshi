<script setup>
import { onMounted, ref } from 'vue'
import { errorMessage } from '../api/http'
import { createKnowledgeBase, deleteKnowledgeBase, updateKnowledgeBase } from '../api/knowledgeBases'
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

onMounted(() => store.load())

/** 写操作的口令错误统一改成可操作提示，其余错误原样展示。 */
function writeError(e, fallback) {
  const message = errorMessage(e, fallback)
  return String(message).includes('口令')
    ? '写入口令缺失或错误：请在页面顶部填写口令后重试'
    : message
}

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
    formError.value = writeError(e, '新建知识库失败')
  } finally {
    creating.value = false
  }
}

function startEdit(kb) {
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
    actionError.value = writeError(e, '保存知识库失败')
  } finally {
    saving.value = false
  }
}

async function removeKb(kb) {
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
    actionError.value = writeError(e, '删除知识库失败')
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
              <button class="ghost-button" @click.stop="startEdit(kb)">编辑</button>
              <button class="danger-button" @click.stop="removeKb(kb)">删除</button>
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
  </main>
</template>
