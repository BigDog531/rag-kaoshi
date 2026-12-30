import { createRouter, createWebHistory } from 'vue-router'
import { setUnauthorizedHandler } from '../api/http'
import { useAuthStore } from '../stores/auth'

const routes = [
  { path: '/', redirect: '/chat' },
  {
    path: '/login',
    name: 'login',
    component: () => import('../views/LoginView.vue'),
  },
  {
    path: '/chat',
    name: 'chat',
    component: () => import('../views/ChatView.vue'),
  },
  {
    path: '/quiz',
    name: 'quiz',
    component: () => import('../views/QuizView.vue'),
  },
  {
    path: '/analysis',
    name: 'analysis',
    component: () => import('../views/AnalysisView.vue'),
  },
  {
    path: '/learning',
    name: 'learning',
    component: () => import('../views/LearningView.vue'),
  },
  {
    path: '/upload',
    name: 'upload',
    component: () => import('../views/UploadView.vue'),
  },
  {
    path: '/knowledge-bases',
    name: 'knowledge-bases',
    component: () => import('../views/KnowledgeBaseView.vue'),
  },
  {
    path: '/exam-points',
    name: 'exam-points',
    component: () => import('../views/ExamPointView.vue'),
  },
  {
    path: '/usage',
    name: 'usage',
    component: () => import('../views/UsageView.vue'),
  },
  {
    path: '/eval',
    name: 'eval',
    component: () => import('../views/EvalView.vue'),
  },
  {
    path: '/settings',
    name: 'settings',
    component: () => import('../views/SettingsView.vue'),
  },
  {
    path: '/admin/users',
    name: 'admin-users',
    component: () => import('../views/AdminUsersView.vue'),
    meta: { admin: true },
  },
  { path: '/:pathMatch(.*)*', redirect: '/chat' },
]

// history 模式：生产由 Nginx try_files 回退 index.html；开发由 Vite 处理
const router = createRouter({
  history: createWebHistory(),
  routes,
})

// 任意接口 401（会话过期、被管理员停用）都退回登录页，并记住原地址
setUnauthorizedHandler(() => {
  const auth = useAuthStore()
  auth.clear()
  const current = router.currentRoute.value
  if (current.name === 'login') return
  // 首次 /api/auth/me 的 401 由路由守卫自己处理，避免和进行中的导航打架
  if (!auth.checked.value) return
  router.replace({ path: '/login', query: { redirect: current.fullPath } }).catch(() => {})
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  // 只问一次 /api/auth/me，之后靠内存里的登录态
  await auth.fetchMe()

  if (to.name === 'login') {
    return auth.user.value ? '/chat' : true
  }
  if (!auth.user.value) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (to.meta.admin && !auth.isAdmin.value) {
    return '/chat'
  }
  return true
})

export default router
