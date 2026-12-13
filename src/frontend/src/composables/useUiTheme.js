import { ref } from 'vue'
import { readStorage, writeStorage } from '../utils/storage'

const THEME_KEY = 'kaoyan-ui-theme'
const LIGHT_COLOR = '#eef0f4'
const DARK_COLOR = '#232325'

const theme = ref('light')
let followSystem = true
let mediaQuery = null

function systemTheme() {
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

function readStoredTheme() {
  const value = readStorage(THEME_KEY)
  return value === 'light' || value === 'dark' ? value : null
}

function paint(value) {
  theme.value = value
  document.documentElement.dataset.theme = value
  const meta = document.querySelector('meta[name="theme-color"]')
  if (meta) {
    meta.setAttribute('content', value === 'dark' ? DARK_COLOR : LIGHT_COLOR)
  }
}

export function initTheme() {
  const stored = readStoredTheme()
  followSystem = stored === null
  paint(stored ?? systemTheme())

  mediaQuery = window.matchMedia?.('(prefers-color-scheme: dark)') ?? null
  mediaQuery?.addEventListener?.('change', () => {
    if (followSystem) paint(systemTheme())
  })
}

export function setTheme(value) {
  if (value !== 'light' && value !== 'dark') return
  followSystem = false
  writeStorage(THEME_KEY, value)
  paint(value)
}

export function toggleTheme() {
  setTheme(theme.value === 'dark' ? 'light' : 'dark')
}

export function useUiTheme() {
  return { theme, setTheme, toggleTheme }
}
