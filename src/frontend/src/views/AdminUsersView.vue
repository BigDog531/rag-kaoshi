<script setup>
import { onMounted, ref } from 'vue'
import {
  createUser,
  listUsers,
  resetPassword,
  updateStatus,
} from '../api/adminUsers'
import { errorMessage } from '../api/http'
import { useAuthStore } from '../stores/auth'

const { user: currentUser } = useAuthStore()

const users = ref([])
const loading = ref(false)
const loadError = ref('')
const actionError = ref('')
const notice = ref('')

const username = ref('')
const password = ref('')
const displayName = ref('')
const creating = ref(false)

onMounted(load)

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    users.value = await listUsers()
  } catch (e) {
    loadError.value = errorMessage(e, '加载用户列表失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  if (creating.value) return
  const name = username.value.trim()
  if (!name || !password.value) {
    actionError.value = '用户名和初始密码都不能为空'
    return
  }
  creating.value = true
  actionError.value = ''
  notice.value = ''
  try {
    const created = await createUser(name, password.value, displayName.value.trim() || null)
    notice.value = `已创建用户 ${created.username}`
    username.value = ''
    password.value = ''
    displayName.value = ''
    await load()
  } catch (e) {
    actionError.value = errorMessage(e, '新建用户失败')
  } finally {
    creating.value = false
  }
}

/** 重置密码：用弹窗输入新密码，密码不会出现在页面上。 */
async function askResetPassword(item) {
  const next = window.prompt(
    `给「${item.displayName || item.username}」设置新密码（8-72 字节，改后该用户所有已登录设备会退出）`,
  )
  if (next === null) return
  if (!next) {
    actionError.value = '新密码不能为空'
    return
  }
  actionError.value = ''
  notice.value = ''
  try {
    await resetPassword(item.id, next)
    notice.value = `已重置 ${item.username} 的密码`
  } catch (e) {
    actionError.value = errorMessage(e, '重置密码失败')
  }
}

async function toggleStatus(item) {
  const disabling = item.status === 'ACTIVE'
  const label = item.displayName || item.username
  if (disabling && isSelf(item)) {
    actionError.value = '不能停用当前登录账号'
    return
  }
  const ok = window.confirm(
    disabling
      ? `确认停用「${label}」？停用后该账号会立即退出登录，且无法再进入。`
      : `确认启用「${label}」？`,
  )
  if (!ok) return
  actionError.value = ''
  notice.value = ''
  try {
    await updateStatus(item.id, disabling ? 'DISABLED' : 'ACTIVE')
    notice.value = `${disabling ? '已停用' : '已启用'} ${item.username}`
    await load()
  } catch (e) {
    actionError.value = errorMessage(e, '修改状态失败')
  }
}

function isSelf(item) {
  return item.id === currentUser.value?.id
}

function formatTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('zh-CN', { hour12: false })
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>用户管理</h2>
      <p class="subtitle">
        管理员只负责建号和重置密码，看不到其他用户的知识库、会话与 API Key。
      </p>
    </header>

    <section class="card">
      <div class="section-header">
        <h3>全部用户</h3>
        <button class="ghost-button" :disabled="loading" @click="load">刷新</button>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="loadError" class="message error">{{ loadError }}</p>
      <div v-else class="table-scroll">
        <table class="user-table">
          <thead>
            <tr>
              <th>用户名</th>
              <th>显示名</th>
              <th>角色</th>
              <th>状态</th>
              <th>创建时间</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in users" :key="item.id">
              <td class="user-name">{{ item.username }}</td>
              <td>{{ item.displayName || '—' }}</td>
              <td>
                <span class="badge" :class="item.role === 'ADMIN' ? 'badge-indexed' : 'badge-pending'">
                  {{ item.role === 'ADMIN' ? '管理员' : '普通用户' }}
                </span>
              </td>
              <td>
                <span class="badge" :class="item.status === 'ACTIVE' ? 'badge-chunked' : 'badge-failed'">
                  {{ item.status === 'ACTIVE' ? '启用' : '已停用' }}
                </span>
              </td>
              <td class="hint">{{ formatTime(item.createdAt) }}</td>
              <td>
                <div class="user-actions">
                  <button class="ghost-button" @click="askResetPassword(item)">重置密码</button>
                  <button
                    class="ghost-button"
                    :disabled="isSelf(item) && item.status === 'ACTIVE'"
                    :title="isSelf(item) && item.status === 'ACTIVE' ? '不能停用当前登录账号' : ''"
                    @click="toggleStatus(item)"
                  >
                    {{ item.status === 'ACTIVE' ? '停用' : '启用' }}
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <p v-if="actionError" class="message error">{{ actionError }}</p>
      <p v-if="notice" class="message success">{{ notice }}</p>
    </section>

    <section class="card">
      <h3>新建用户</h3>
      <p class="hint">
        用户名 3-32 位小写字母、数字、下划线或短横线；密码 8-72 字节。新用户从空白知识库开始。
      </p>
      <div class="form-grid">
        <label class="field">
          <span class="field-label">用户名</span>
          <input v-model="username" type="text" maxlength="32" placeholder="例如：zhangsan" />
        </label>
        <label class="field">
          <span class="field-label">初始密码</span>
          <input
            v-model="password"
            type="password"
            autocomplete="new-password"
            placeholder="至少 8 字节"
          />
        </label>
        <label class="field">
          <span class="field-label">显示名（可选）</span>
          <input v-model="displayName" type="text" maxlength="64" placeholder="例如：张三" />
        </label>
      </div>
      <button class="primary-button" :disabled="creating" @click="submit">
        {{ creating ? '创建中…' : '创建用户' }}
      </button>
    </section>
  </main>
</template>
