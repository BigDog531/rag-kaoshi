<script setup>
import { computed } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { useAuthStore } from './stores/auth'
import { useKnowledgeBaseStore } from './stores/knowledgeBase'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const knowledgeBaseStore = useKnowledgeBaseStore()

const { user, isAdmin } = auth

// 登录页整页只渲染表单，不显示主导航；首次导航前也不渲染，避免闪一下空账号信息
const bare = computed(() => !route.name || route.name === 'login')

async function handleLogout() {
  await auth.logout()
  // 换了账号就不能继续看到上一个用户的知识库
  knowledgeBaseStore.reset()
  await router.push('/login')
}
</script>

<template>
  <div v-if="bare" class="app-shell">
    <RouterView />
  </div>

  <div v-else class="app-shell">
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
        <RouterLink to="/quiz" class="tab">刷题</RouterLink>
        <RouterLink to="/analysis" class="tab">分析</RouterLink>
        <RouterLink to="/upload" class="tab">资料上传</RouterLink>
        <RouterLink to="/knowledge-bases" class="tab">知识库</RouterLink>
        <RouterLink to="/usage" class="tab">用量</RouterLink>
        <RouterLink to="/eval" class="tab">评测</RouterLink>
      </nav>

      <div class="account">
        <span class="account-name">{{ user?.displayName || user?.username }}</span>
        <span v-if="isAdmin" class="badge badge-indexed">管理员</span>
        <RouterLink to="/settings" class="tab">API 设置</RouterLink>
        <RouterLink v-if="isAdmin" to="/admin/users" class="tab">用户管理</RouterLink>
        <button class="ghost-button" @click="handleLogout">退出</button>
      </div>
    </header>

    <RouterView />
  </div>
</template>
