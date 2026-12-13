<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import AppIcon from './components/AppIcon.vue'
import { useUiTheme } from './composables/useUiTheme'
import { useAuthStore } from './stores/auth'
import { useKnowledgeBaseStore } from './stores/knowledgeBase'
import { readStorage, writeStorage } from './utils/storage'
import { isDesktopBrowserFullscreen } from './utils/browser'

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
const minimized = ref(false)
const maximized = ref(false)
const browserFullscreen = ref(false)
const fullscreenHintDismissed = ref(false)

const displayInitial = computed(() => {
  const name = user.value?.displayName || user.value?.username || ''
  return name.trim().slice(0, 1).toUpperCase() || '考'
})

const themeTitle = computed(() => (theme.value === 'dark' ? '切换到浅色模式' : '切换到深色模式'))
const navTitle = computed(() => (navCollapsed.value ? '展开导航' : '收起导航'))
const titlebarTitle = computed(() => (minimized.value ? '考研知识库 · 应用已收起' : '考研知识库'))
const maximizeTitle = computed(() => (maximized.value ? '还原应用内全屏' : '应用内全屏'))
const fullscreenHintText = computed(() => {
  if (minimized.value || !browserFullscreen.value || fullscreenHintDismissed.value) return ''
  return '浏览器当前处于全屏，Edge 会隐藏最小化按钮；按 F11 或 Esc 退出全屏后即可最小化。'
})

watch(
  () => route.fullPath,
  () => {
    mobileNavOpen.value = false
  },
)

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('resize', detectBrowserFullscreen)
  detectBrowserFullscreen()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('resize', detectBrowserFullscreen)
})

function detectBrowserFullscreen() {
  browserFullscreen.value = isDesktopBrowserFullscreen({
    innerHeight: window.innerHeight,
    outerHeight: window.outerHeight,
    screenHeight: window.screen?.height ?? 0,
    userAgent: navigator.userAgent,
  })
  if (!browserFullscreen.value) fullscreenHintDismissed.value = false
}

function onKeydown(event) {
  if (event.key !== 'Escape') return
  if (mobileNavOpen.value) {
    mobileNavOpen.value = false
    return
  }
  if (minimized.value) restoreWindow()
}

function minimizeWindow() {
  mobileNavOpen.value = false
  // 故意保留 maximized：从全屏最小化后，点标题栏可回到全屏
  minimized.value = true
}

function restoreWindow() {
  minimized.value = false
}

function toggleMaximize() {
  minimized.value = false
  maximized.value = !maximized.value
}

function onTitlebarClick(event) {
  // 最小化后点标题栏任意空白处还原；点按钮时交给按钮自己的行为
  if (minimized.value && !event.target.closest?.('button')) restoreWindow()
}

async function handleClose() {
  const ok = window.confirm('关闭窗口会退出当前账号，确认退出登录？')
  if (ok) await handleLogout()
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
  minimized.value = false
  maximized.value = false
  await auth.logout()
  // 换了账号就不能继续看到上一个用户的知识库
  knowledgeBaseStore.reset()
  await router.push('/login')
}
</script>

<template>
  <RouterView v-if="bare" />

  <div v-else class="app-stage" :class="{ 'is-minimized': minimized, 'is-maximized': maximized }">
    <div
      class="app-window"
      :class="{ 'is-minimized': minimized, 'is-maximized': maximized }"
      :data-nav-collapsed="navCollapsed ? 'true' : 'false'"
    >
      <header class="titlebar" :title="minimized ? '点击还原窗口' : undefined" @click="onTitlebarClick">
        <div class="traffic">
          <button
            class="traffic-dot traffic-close"
            type="button"
            title="退出登录"
            aria-label="关闭窗口并退出登录"
            @click.stop="handleClose"
          ></button>
          <button
            class="traffic-dot traffic-min"
            type="button"
            :title="minimized ? '还原应用界面' : '收起应用界面（不收起浏览器）'"
            :aria-label="minimized ? '还原应用界面' : '收起应用界面（不收起浏览器）'"
            :aria-pressed="minimized"
            @click.stop="minimized ? restoreWindow() : minimizeWindow()"
          ></button>
          <button
            class="traffic-dot traffic-max"
            type="button"
            :title="maximizeTitle"
            :aria-label="maximizeTitle"
            :aria-pressed="maximized"
            @click.stop="toggleMaximize"
          ></button>
        </div>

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

        <span class="titlebar-title">{{ titlebarTitle }}</span>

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

      <div
        v-if="fullscreenHintText"
        class="browser-fullscreen-hint"
      >
        <span>{{ fullscreenHintText }}</span>
        <button class="hint-close" type="button" @click="fullscreenHintDismissed = true">知道了</button>
      </div>
      <div class="sr-only" role="status" aria-live="polite">{{ fullscreenHintText }}</div>

      <div v-show="!minimized" class="window-body">
        <aside id="app-sidebar" class="app-sidebar" :class="{ open: mobileNavOpen }" aria-label="主导航">
          <div class="sidebar-brand">
            <span class="logo">408</span>
            <div class="brand-text">
              <p class="brand-name">考研知识库</p>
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
