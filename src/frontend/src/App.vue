<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import AppIcon from './components/AppIcon.vue'
import { useUiTheme } from './composables/useUiTheme'
import { useAuthStore } from './stores/auth'
import { useKnowledgeBaseStore } from './stores/knowledgeBase'
import { readStorage, writeStorage } from './utils/storage'

const NAV_KEY = 'kaoyan-ui-nav-collapsed'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const knowledgeBaseStore = useKnowledgeBaseStore()
const { theme, toggleTheme } = useUiTheme()

const { user, isAdmin } = auth

// 登录页整页只渲染表单，不显示主导航；首次导航前也不渲染，避免闪一下空账号信息
const bare = computed(() => !route.name || route.name === 'login')

const navCollapsed = ref(readNavCollapsed())
const mobileNavOpen = ref(false)

const displayInitial = computed(() => {
  const name = user.value?.displayName || user.value?.username || ''
  return name.trim().slice(0, 1).toUpperCase() || 'R'
})

const themeTitle = computed(() => (theme.value === 'dark' ? '切换到浅色模式' : '切换到深色模式'))
const navTitle = computed(() => (navCollapsed.value ? '展开导航' : '收起导航'))

watch(
  () => route.fullPath,
  () => {
    mobileNavOpen.value = false
  },
)

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
})

function onKeydown(event) {
  if (event.key === 'Escape' && mobileNavOpen.value) {
    mobileNavOpen.value = false
  }
}

function readNavCollapsed() {
  return readStorage(NAV_KEY) === '1'
}

function toggleNav() {
  navCollapsed.value = !navCollapsed.value
  writeStorage(NAV_KEY, navCollapsed.value ? '1' : '0')
}

async function handleLogout() {
  mobileNavOpen.value = false
  await auth.logout()
  // 换了账号就不能继续看到上一个用户的知识库
  knowledgeBaseStore.reset()
  await router.push('/login')
}
</script>

<template>
  <RouterView v-if="bare" />

  <div v-else class="app-stage">
    <div
      class="app-window"
      :data-nav-collapsed="navCollapsed ? 'true' : 'false'"
    >
      <header class="titlebar">
        <button
          class="icon-button titlebar-menu"
          aria-label="打开导航"
          :aria-expanded="mobileNavOpen"
          aria-controls="app-sidebar"
          @click="mobileNavOpen = !mobileNavOpen"
        >
          <AppIcon name="menu" />
        </button>

        <button
          class="icon-button titlebar-nav-toggle"
          :aria-pressed="navCollapsed"
          :title="navTitle"
          :aria-label="navTitle"
          @click="toggleNav"
        >
          <AppIcon name="panel-left" />
        </button>

        <span class="titlebar-title">rag知识问答库</span>

        <div class="titlebar-right">
          <span class="titlebar-status">本地部署 · pgvector</span>
          <button
            class="icon-button"
            :title="themeTitle"
            :aria-label="themeTitle"
            @click="toggleTheme"
          >
            <AppIcon :name="theme === 'dark' ? 'sun' : 'moon'" />
          </button>
        </div>
      </header>

      <div class="window-body">
        <aside id="app-sidebar" class="app-sidebar" :class="{ open: mobileNavOpen }" aria-label="主导航">
          <div class="sidebar-brand">
            <span class="logo">RAG</span>
            <div class="brand-text">
              <p class="brand-name">rag知识问答库</p>
              <p class="brand-sub">资料驱动问答</p>
            </div>
          </div>

          <nav class="sidebar-nav">
            <div class="nav-group">
              <p class="nav-label">学习</p>
              <RouterLink to="/chat" class="nav-item" title="问答">
                <AppIcon name="chat" />
                <span class="nav-text">问答</span>
              </RouterLink>
              <RouterLink to="/quiz" class="nav-item" title="刷题">
                <AppIcon name="quiz" />
                <span class="nav-text">刷题</span>
              </RouterLink>
              <RouterLink to="/analysis" class="nav-item" title="分析">
                <AppIcon name="analysis" />
                <span class="nav-text">分析</span>
              </RouterLink>
              <RouterLink to="/learning" class="nav-item" title="学习闭环">
                <AppIcon name="loop" />
                <span class="nav-text">学习闭环</span>
              </RouterLink>
            </div>

            <div class="nav-group">
              <p class="nav-label">资料</p>
              <RouterLink to="/upload" class="nav-item" title="资料上传">
                <AppIcon name="upload" />
                <span class="nav-text">资料上传</span>
              </RouterLink>
              <RouterLink to="/knowledge-bases" class="nav-item" title="知识库">
                <AppIcon name="book" />
                <span class="nav-text">知识库</span>
              </RouterLink>
              <RouterLink to="/exam-points" class="nav-item" title="考点">
                <AppIcon name="check" />
                <span class="nav-text">考点</span>
              </RouterLink>
            </div>

            <div class="nav-group">
              <p class="nav-label">数据</p>
              <RouterLink to="/usage" class="nav-item" title="用量">
                <AppIcon name="usage" />
                <span class="nav-text">用量</span>
              </RouterLink>
              <RouterLink to="/eval" class="nav-item" title="评测">
                <AppIcon name="eval" />
                <span class="nav-text">评测</span>
              </RouterLink>
            </div>

            <div class="nav-group">
              <p class="nav-label">系统</p>
              <RouterLink to="/settings" class="nav-item" title="API 设置">
                <AppIcon name="settings" />
                <span class="nav-text">API 设置</span>
              </RouterLink>
              <RouterLink v-if="isAdmin" to="/admin/users" class="nav-item" title="用户管理">
                <AppIcon name="users" />
                <span class="nav-text">用户管理</span>
              </RouterLink>
            </div>
          </nav>

          <div class="sidebar-account">
            <span class="avatar">{{ displayInitial }}</span>
            <div class="account-meta">
              <p class="account-name">{{ user?.displayName || user?.username || '未登录' }}</p>
              <p class="account-role">{{ isAdmin ? '管理员' : '普通用户' }}</p>
            </div>
            <button class="icon-button account-logout" title="退出登录" aria-label="退出登录" @click="handleLogout">
              <AppIcon name="logout" />
            </button>
          </div>
        </aside>

        <button
          v-if="mobileNavOpen"
          class="nav-scrim"
          aria-label="关闭导航"
          @click="mobileNavOpen = false"
        ></button>

        <div class="app-content">
          <RouterView />
        </div>
      </div>
    </div>
  </div>
</template>
