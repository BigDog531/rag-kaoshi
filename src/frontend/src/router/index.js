import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  { path: '/', redirect: '/chat' },
  {
    path: '/chat',
    name: 'chat',
    component: () => import('../views/ChatView.vue'),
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
  { path: '/:pathMatch(.*)*', redirect: '/chat' },
]

// history 模式：生产由 Nginx try_files 回退 index.html；开发由 Vite 处理
export default createRouter({
  history: createWebHistory(),
  routes,
})
