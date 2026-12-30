import { mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import App from '../App.vue'
import { useAuthStore } from '../stores/auth'
import { useUiTheme } from '../composables/useUiTheme'

const StubView = { template: '<div class="stub-view" />' }

let mounted = []

const ROUTES = [
  ['chat', '/chat'],
  ['quiz', '/quiz'],
  ['analysis', '/analysis'],
  ['learning', '/learning'],
  ['upload', '/upload'],
  ['knowledge-bases', '/knowledge-bases'],
  ['exam-points', '/exam-points'],
  ['usage', '/usage'],
  ['eval', '/eval'],
  ['settings', '/settings'],
  ['admin-users', '/admin/users'],
]

function makeRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      ...ROUTES.map(([name, path]) => ({ path, name, component: StubView })),
      { path: '/login', name: 'login', component: StubView },
    ],
  })
}

async function mountApp() {
  const router = makeRouter()
  await router.push('/chat')
  const wrapper = mount(App, { global: { plugins: [router] } })
  mounted.push(wrapper)
  await router.isReady()
  await wrapper.vm.$nextTick()
  return { wrapper, router }
}

describe('App 窗口壳', () => {
  afterEach(() => {
    mounted.forEach((wrapper) => wrapper.unmount())
    mounted = []
  })

  beforeEach(() => {
    localStorage.clear()
    useUiTheme().setTheme('light')
    const auth = useAuthStore()
    auth.checked.value = true
    auth.user.value = { username: 'admin', displayName: '管理员', role: 'ADMIN' }
  })

  it('登录后渲染窗口壳与完整导航', async () => {
    const { wrapper } = await mountApp()

    expect(wrapper.find('.app-window').exists()).toBe(true)
    expect(wrapper.find('.titlebar-title').text()).toBe('rag知识问答库')
    expect(wrapper.find('.brand-name').text()).toBe('rag知识问答库')
    expect(wrapper.findAll('.nav-item')).toHaveLength(11)
    expect(wrapper.text()).toContain('资料上传')
    expect(wrapper.text()).toContain('学习闭环')
    expect(wrapper.text()).toContain('用户管理')
  })

  it('普通用户看不到用户管理入口', async () => {
    const auth = useAuthStore()
    auth.user.value = { username: 'test', displayName: '测试员', role: 'USER' }

    const { wrapper } = await mountApp()

    expect(wrapper.findAll('.nav-item')).toHaveLength(10)
    expect(wrapper.text()).not.toContain('用户管理')
  })

  it('侧栏折叠按钮会持久化状态', async () => {
    const { wrapper } = await mountApp()
    const toggle = wrapper.find('.titlebar-nav-toggle')

    expect(toggle.attributes('aria-pressed')).toBe('false')
    await toggle.trigger('click')
    expect(toggle.attributes('aria-pressed')).toBe('true')
    expect(localStorage.getItem('kaoyan-ui-nav-collapsed')).toBe('1')

    await toggle.trigger('click')
    expect(toggle.attributes('aria-pressed')).toBe('false')
    expect(localStorage.getItem('kaoyan-ui-nav-collapsed')).toBe('0')
  })

  it('标题栏主题按钮切换深浅色', async () => {
    const { wrapper } = await mountApp()
    expect(document.documentElement.dataset.theme).toBe('light')

    await wrapper.find('.titlebar-right .icon-button').trigger('click')

    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(localStorage.getItem('kaoyan-ui-theme')).toBe('dark')
  })

  it('标题栏不再渲染三色圆点与全屏提示', async () => {
    const { wrapper } = await mountApp()

    expect(wrapper.find('.traffic').exists()).toBe(false)
    expect(wrapper.findAll('.traffic-dot')).toHaveLength(0)
    expect(wrapper.find('.browser-fullscreen-hint').exists()).toBe(false)
  })

  it('移动端抽屉可打开并用 Esc 关闭', async () => {
    const { wrapper } = await mountApp()
    const menu = wrapper.find('.titlebar-menu')

    await menu.trigger('click')
    expect(wrapper.find('.app-sidebar').classes()).toContain('open')
    expect(wrapper.find('.nav-scrim').exists()).toBe(true)

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.app-sidebar').classes()).not.toContain('open')
    expect(wrapper.find('.nav-scrim').exists()).toBe(false)
  })
})
