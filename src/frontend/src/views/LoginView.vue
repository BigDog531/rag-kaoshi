<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import { useUiTheme } from '../composables/useUiTheme'
import { errorMessage } from '../api/http'
import { useAuthStore } from '../stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { theme, toggleTheme } = useUiTheme()

const username = ref('')
const password = ref('')
const submitting = ref(false)
const error = ref('')
const themeTitle = computed(() => (theme.value === 'dark' ? '切换到浅色模式' : '切换到深色模式'))

/** 只接受站内路径，避免 ?redirect=//evil.com 这种开放跳转。 */
function safeRedirect() {
  const target = route.query.redirect
  if (typeof target === 'string' && target.startsWith('/') && !target.startsWith('//')) {
    return target
  }
  return '/chat'
}

async function submit() {
  if (submitting.value) return
  const name = username.value.trim()
  if (!name || !password.value) {
    error.value = '请输入用户名和密码'
    return
  }
  submitting.value = true
  error.value = ''
  try {
    await auth.login(name, password.value)
    await router.replace(safeRedirect())
  } catch (e) {
    error.value = errorMessage(e, '登录失败')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <main class="login-stage">
    <div class="login-window">
      <header class="titlebar">
        <div class="traffic" aria-hidden="true">
          <i></i>
          <i></i>
          <i></i>
        </div>
        <span class="titlebar-title">考研知识库</span>
        <div class="titlebar-right">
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

      <div class="login-body">
        <section class="login-card">
          <div class="login-brand">
            <span class="brand-mark">408</span>
            <div>
              <h1>考研知识库问答</h1>
              <p class="brand-sub">登录后只能看到自己的知识库与设置</p>
            </div>
          </div>

          <form class="login-form" @submit.prevent="submit">
            <label class="field">
              <span class="field-label">用户名</span>
              <input
                v-model="username"
                type="text"
                autocomplete="username"
                placeholder="请输入用户名"
                autofocus
              />
            </label>
            <label class="field">
              <span class="field-label">密码</span>
              <input
                v-model="password"
                type="password"
                autocomplete="current-password"
                placeholder="请输入密码"
              />
            </label>

            <button class="primary-button" type="submit" :disabled="submitting">
              {{ submitting ? '登录中…' : '登录' }}
            </button>
            <p v-if="error" class="message error">{{ error }}</p>
          </form>

          <p class="hint">账号由管理员创建；忘记密码请联系管理员重置。</p>
        </section>
      </div>
    </div>
  </main>
</template>
