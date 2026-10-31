<script setup>
import { onMounted, ref, watch } from 'vue'
import { RouterLink, RouterView } from 'vue-router'
import { getWriteToken, setWriteToken } from './api/http'
import { useKnowledgeBaseStore } from './stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const token = ref(getWriteToken())
const tokenSaved = ref(false)
let savedTimer = null

watch(token, (value) => {
  setWriteToken(value)
  tokenSaved.value = true
  clearTimeout(savedTimer)
  savedTimer = setTimeout(() => {
    tokenSaved.value = false
  }, 1800)
})

onMounted(() => store.load())
</script>

<template>
  <div class="app-shell">
    <header class="app-header">
      <div class="brand">
        <span class="brand-mark">408</span>
        <div>
          <h1>考研知识库问答</h1>
          <p class="brand-sub">上传资料 → 自动解析入库 → 基于资料问答</p>
        </div>
      </div>

      <nav class="tabs">
        <RouterLink to="/chat" class="tab">问答</RouterLink>
        <RouterLink to="/upload" class="tab">资料上传</RouterLink>
        <RouterLink to="/knowledge-bases" class="tab">知识库</RouterLink>
      </nav>

      <label class="token-field">
        <span class="token-label">写入口令</span>
        <input
          v-model="token"
          type="password"
          placeholder="未配置可留空"
          autocomplete="off"
        />
        <span class="token-saved" :class="{ visible: tokenSaved }">已保存</span>
      </label>
    </header>

    <RouterView />
  </div>
</template>
