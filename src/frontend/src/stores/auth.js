import { computed, ref } from 'vue'
import {
  fetchMe as fetchMeApi,
  login as loginApi,
  logout as logoutApi,
} from '../api/auth'

// 项目没有引入 Pinia，沿用 knowledgeBase store 的模块级单例写法
const user = ref(null)
// checked：是否已经问过 /api/auth/me，路由守卫靠它只查一次
const checked = ref(false)

const isAdmin = computed(() => user.value?.role === 'ADMIN')

/** 查询当前用户；401 视为未登录，不向调用方抛错。 */
async function fetchMe(force = false) {
  if (checked.value && !force) return user.value
  try {
    user.value = await fetchMeApi()
  } catch {
    // 401 = 未登录；网络异常也按未登录处理，避免路由守卫被卡住
    user.value = null
  } finally {
    checked.value = true
  }
  return user.value
}

async function login(username, password) {
  user.value = await loginApi(username, password)
  checked.value = true
  return user.value
}

async function logout() {
  try {
    await logoutApi()
  } catch {
    // 会话已失效时后端也会返回 401，退出仍要清空本地状态
  } finally {
    user.value = null
    checked.value = true
  }
}

/** 401 兜底处理用：只清空内存里的用户，不再发请求。 */
function clear() {
  user.value = null
}

export function useAuthStore() {
  return {
    user,
    checked,
    isAdmin,
    fetchMe,
    login,
    logout,
    clear,
  }
}
