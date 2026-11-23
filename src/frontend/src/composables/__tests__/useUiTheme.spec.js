import { beforeEach, describe, expect, it, vi } from 'vitest'

let listeners = []

function installMatchMedia(matches) {
  listeners = []
  const mql = {
    matches,
    addEventListener: (type, cb) => {
      if (type === 'change') listeners.push(cb)
    },
    removeEventListener: () => {},
  }
  window.matchMedia = vi.fn(() => mql)
  return {
    fire(next) {
      mql.matches = next
      listeners.forEach((cb) => cb({ matches: next }))
    },
  }
}

async function loadTheme() {
  vi.resetModules()
  return import('../useUiTheme.js')
}

function readMeta() {
  return document.querySelector('meta[name="theme-color"]').getAttribute('content')
}

describe('useUiTheme', () => {
  beforeEach(() => {
    localStorage.clear()
    document.documentElement.removeAttribute('data-theme')
    if (!document.querySelector('meta[name="theme-color"]')) {
      const meta = document.createElement('meta')
      meta.setAttribute('name', 'theme-color')
      document.head.appendChild(meta)
    }
  })

  it('没有本地偏好时跟随系统深色，并同步 meta', async () => {
    installMatchMedia(true)
    const { initTheme, useUiTheme } = await loadTheme()

    initTheme()

    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(useUiTheme().theme.value).toBe('dark')
    expect(readMeta()).toBe('#232325')
  })

  it('系统主题变化时，跟随模式下实时切换', async () => {
    const system = installMatchMedia(false)
    const { initTheme, useUiTheme } = await loadTheme()
    initTheme()
    expect(useUiTheme().theme.value).toBe('light')

    system.fire(true)

    expect(useUiTheme().theme.value).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  it('本地偏好优先于系统，且不再跟随系统变化', async () => {
    const system = installMatchMedia(true)
    const { initTheme, useUiTheme } = await loadTheme()
    localStorage.setItem('kaoyan-ui-theme', 'light')

    initTheme()
    expect(useUiTheme().theme.value).toBe('light')

    system.fire(true)
    expect(useUiTheme().theme.value).toBe('light')
  })

  it('toggleTheme 会写入 localStorage 并切换 data-theme', async () => {
    installMatchMedia(false)
    const { initTheme, useUiTheme } = await loadTheme()
    initTheme()

    useUiTheme().toggleTheme()

    expect(useUiTheme().theme.value).toBe('dark')
    expect(localStorage.getItem('kaoyan-ui-theme')).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')

    useUiTheme().toggleTheme()
    expect(localStorage.getItem('kaoyan-ui-theme')).toBe('light')
  })

  it('setTheme 只接受 light / dark', async () => {
    installMatchMedia(false)
    const { initTheme, useUiTheme } = await loadTheme()
    initTheme()

    useUiTheme().setTheme('blue')

    expect(useUiTheme().theme.value).toBe('light')
    expect(localStorage.getItem('kaoyan-ui-theme')).toBeNull()
  })
})
