<script setup>
import { onMounted, ref } from 'vue'
import { errorMessage } from '../api/http'
import { createKnowledgeBase } from '../api/knowledgeBases'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading, error: loadError } = store

const name = ref('')
const description = ref('')
const creating = ref(false)
const formError = ref('')
const created = ref(null)

onMounted(() => store.load())

async function submit() {
  const trimmed = name.value.trim()
  if (!trimmed || creating.value) return

  creating.value = true
  formError.value = ''
  created.value = null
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
    if (String(formError.value).includes('口令')) {
      formError.value = '写入口令缺失或错误：请在页面顶部填写口令后重试'
    }
  } finally {
    creating.value = false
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
          <div>
            <p class="kb-name">{{ kb.name }}</p>
            <p class="hint">{{ kb.description || '暂无描述' }}</p>
          </div>
          <span v-if="String(kb.id) === selectedKbId" class="badge badge-indexed">当前使用</span>
        </li>
      </ul>

      <p v-if="loadError" class="message error">{{ loadError }}</p>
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
