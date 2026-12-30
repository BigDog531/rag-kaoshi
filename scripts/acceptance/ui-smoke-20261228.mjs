/** 全路由前端巡检：真实登录 + 逐页加载 + 控制台报错检查 + 重点页截图。 */
import { spawn } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const OUT = resolve(ROOT, 'docs/proof/acceptance-20261228')
const CHROME_CANDIDATES = [
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
]
const PORT = 9334
const BASE = 'http://localhost:8081'
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

function readAdminPassword() {
  const env = readFileSync(resolve(ROOT, '.env'), 'utf8')
  const line = env.split(/\r?\n/).find((row) => row.startsWith('ADMIN_PASSWORD='))
  return line ? line.slice('ADMIN_PASSWORD='.length).trim() : ''
}

async function waitFor(fn, timeoutMs = 15000, interval = 200) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    try { const v = await fn(); if (v) return v } catch {}
    await sleep(interval)
  }
  throw new Error('等待超时')
}

class Cdp {
  constructor(wsUrl) {
    this.ws = new WebSocket(wsUrl)
    this.seq = 0
    this.pending = new Map()
    this.consoleErrors = []
    this.ready = new Promise((resolveReady, rejectReady) => {
      this.ws.addEventListener('open', () => resolveReady())
      this.ws.addEventListener('error', (e) => rejectReady(new Error(`WS 错误：${e.message || e}`)))
    })
    this.ws.addEventListener('message', (event) => {
      const msg = JSON.parse(event.data)
      if (msg.id) {
        const p = this.pending.get(msg.id)
        if (p) {
          this.pending.delete(msg.id)
          if (msg.error) p.reject(new Error(JSON.stringify(msg.error)))
          else p.resolve(msg.result)
        }
        return
      }
      if (msg.method === 'Runtime.exceptionThrown') {
        this.consoleErrors.push(`exception: ${msg.params?.exceptionDetails?.text || ''}`)
      }
      if (msg.method === 'Runtime.consoleAPICalled' && msg.params?.type === 'error') {
        const text = (msg.params.args || []).map((arg) => arg.value ?? arg.description ?? '').join(' ')
        this.consoleErrors.push(`console.error: ${text}`)
      }
    })
  }
  async send(method, params = {}) {
    await this.ready
    const id = ++this.seq
    return new Promise((resolveP, rejectP) => {
      this.pending.set(id, { resolve: resolveP, reject: rejectP })
      this.ws.send(JSON.stringify({ id, method, params }))
    })
  }
  async eval(expression) {
    const r = await this.send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true })
    if (r.exceptionDetails) throw new Error(`页面脚本异常：${r.exceptionDetails.text}`)
    return r.result?.value
  }
  close() { try { this.ws.close() } catch {} }
}

const ROUTES = [
  ['/chat', '知识库'],
  ['/quiz', '刷题'],
  ['/learning', '学习闭环'],
  ['/analysis', '外部'],
  ['/upload', '上传'],
  ['/knowledge-bases', '知识库'],
  ['/exam-points', '考点'],
  ['/usage', '用量'],
  ['/eval', '评测'],
  ['/settings', '模型'],
  ['/admin/users', '用户'],
]
const SHOTS = ['/quiz', '/exam-points', '/learning']

async function main() {
  const chrome = CHROME_CANDIDATES.find((c) => existsSync(c))
  if (!chrome) throw new Error('未找到 Chrome/Edge')
  mkdirSync(OUT, { recursive: true })
  const profileDir = resolve(OUT, '.chrome-ui-profile')
  try {
    rmSync(profileDir, { recursive: true, force: true })
  } catch (e) {
    console.log(`  沿用已有临时浏览器配置目录（${e.code || '清理受限'}）`)
  }
  mkdirSync(profileDir, { recursive: true })
  const child = spawn(chrome, [
    '--headless=new', `--remote-debugging-port=${PORT}`, `--user-data-dir=${profileDir}`,
    '--window-size=1440,1000', '--no-first-run', '--no-default-browser-check',
    '--disable-gpu', '--disable-extensions', 'about:blank',
  ], { stdio: 'ignore' })
  let cdp = null
  const results = []
  try {
    await waitFor(async () => (await fetch(`http://127.0.0.1:${PORT}/json/version`)).ok, 20000)
    const tab = await (await fetch(`http://127.0.0.1:${PORT}/json/new?about:blank`, { method: 'PUT' })).json()
    cdp = new Cdp(tab.webSocketDebuggerUrl)
    await cdp.send('Page.enable')
    await cdp.send('Runtime.enable')
    await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false })

    await cdp.send('Page.navigate', { url: `${BASE}/login` })
    await waitFor(() => cdp.eval(`document.querySelectorAll('.login-form input').length >= 2`), 15000)
    const filled = await cdp.eval(`(() => {
      const set = (el, v) => {
        const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
        setter.call(el, v); el.dispatchEvent(new Event('input', { bubbles: true }));
      };
      const inputs = document.querySelectorAll('.login-form input');
      set(inputs[0], 'admin'); set(inputs[1], ${JSON.stringify(readAdminPassword())});
      document.querySelector('.login-form button').click();
      return inputs.length;
    })()`)
    if (filled !== 2) throw new Error('登录表单填写失败')
    await waitFor(() => cdp.eval(`location.pathname === '/chat'`), 15000)

    for (const [route, keyword] of ROUTES) {
      const before = cdp.consoleErrors.length
      await cdp.send('Page.navigate', { url: BASE + route })
      await sleep(900)
      let ok = false, textLen = 0, errMsg = ''
      try {
        ok = await waitFor(() => cdp.eval(`document.body.innerText.includes(${JSON.stringify(keyword)})`), 12000)
      } catch { ok = false }
      textLen = await cdp.eval('document.body.innerText.length')
      const newErrors = cdp.consoleErrors.slice(before)
      const realErrors = newErrors.filter((e) => !e.includes('favicon'))
      if (realErrors.length) errMsg = realErrors.join(' | ')
      const pass = ok && textLen > 20 && realErrors.length === 0
      results.push({ route, ok: pass, textLen, errors: realErrors })
      console.log(`${pass ? 'PASS' : 'FAIL'}  ${route}  关键词=${keyword} 文本长度=${textLen} 控制台错误=${realErrors.length}${errMsg ? ' ' + errMsg : ''}`)
      if (SHOTS.includes(route) && pass) {
        await sleep(700)
        const metrics = await cdp.send('Page.getLayoutMetrics')
        const height = Math.min(Math.max(metrics.cssContentSize.height, 900), 6000)
        const shot = await cdp.send('Page.captureScreenshot', {
          format: 'png', captureBeyondViewport: true,
          clip: { x: 0, y: 0, width: 1440, height, scale: 1 },
        })
        const file = resolve(OUT, `ui-${route.slice(1).replace('/', '-')}.png`)
        writeFileSync(file, Buffer.from(shot.data, 'base64'))
        console.log(`  截图：${file}`)
      }
    }
    writeFileSync(resolve(OUT, 'ui-smoke-results.json'), JSON.stringify(results, null, 2), 'utf8')
    if (results.some((r) => !r.ok)) process.exitCode = 1
  } finally {
    cdp?.close()
    child.kill()
    await sleep(400)
    try {
      rmSync(profileDir, { recursive: true, force: true })
    } catch (e) {
      console.log(`  临时浏览器配置目录保留（${e.code || '清理受限'}）：${profileDir}`)
    }
  }
}

main().catch((e) => { console.error('UI 巡检异常：', e); process.exitCode = 1 })
