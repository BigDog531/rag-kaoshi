/**
 * 用本机 Chrome 无头模式截取学习闭环页面（真实登录 + 真实数据），存到 docs/proof/。
 * 不写入任何业务数据：只登录、打开 /learning、点第一个「练习薄弱考点」链接进 /quiz 截图。
 *
 * 用法：node scripts/screenshot-learning-loop.mjs
 */
import { spawn } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const PROOF = resolve(ROOT, 'docs/proof')
const CHROME_CANDIDATES = [
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
]
const PORT = 9333
const BASE = 'http://localhost:8081'

function readAdminPassword() {
  if (process.env.ADMIN_PASSWORD) return process.env.ADMIN_PASSWORD
  const env = readFileSync(resolve(ROOT, '.env'), 'utf8')
  const line = env.split(/\r?\n/).find((row) => row.startsWith('ADMIN_PASSWORD='))
  return line ? line.slice('ADMIN_PASSWORD='.length).trim() : ''
}

const sleep = (ms) => new Promise((resolvePromise) => setTimeout(resolvePromise, ms))

async function waitFor(fn, timeoutMs = 15000, interval = 200) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    try {
      const value = await fn()
      if (value) return value
    } catch {
      // 继续等
    }
    await sleep(interval)
  }
  throw new Error('等待超时')
}

class Cdp {
  constructor(wsUrl) {
    this.ws = new WebSocket(wsUrl)
    this.seq = 0
    this.pending = new Map()
    this.events = []
    this.consoleErrors = []
    this.ready = new Promise((resolveReady, rejectReady) => {
      this.ws.addEventListener('open', () => resolveReady())
      this.ws.addEventListener('error', (e) => rejectReady(new Error(`WS 错误：${e.message || e}`)))
    })
    this.ws.addEventListener('message', (event) => {
      const msg = JSON.parse(event.data)
      if (msg.id) {
        const pending = this.pending.get(msg.id)
        if (pending) {
          this.pending.delete(msg.id)
          if (msg.error) pending.reject(new Error(JSON.stringify(msg.error)))
          else pending.resolve(msg.result)
        }
        return
      }
      this.events.push(msg)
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
    return new Promise((resolvePromise, rejectPromise) => {
      this.pending.set(id, { resolve: resolvePromise, reject: rejectPromise })
      this.ws.send(JSON.stringify({ id, method, params }))
    })
  }

  async eval(expression) {
    const result = await this.send('Runtime.evaluate', {
      expression,
      awaitPromise: true,
      returnByValue: true,
    })
    if (result.exceptionDetails) {
      throw new Error(`页面脚本异常：${result.exceptionDetails.text}`)
    }
    return result.result?.value
  }

  close() {
    try {
      this.ws.close()
    } catch {
      // ignore
    }
  }
}

async function main() {
  const chrome = CHROME_CANDIDATES.find((candidate) => existsSync(candidate))
  if (!chrome) throw new Error('未找到 Chrome/Edge')
  if (!existsSync(PROOF)) mkdirSync(PROOF, { recursive: true })
  const profileDir = resolve(PROOF, '.chrome-screenshot-profile')
  rmSync(profileDir, { recursive: true, force: true })
  mkdirSync(profileDir, { recursive: true })

  const child = spawn(
    chrome,
    [
      '--headless=new',
      `--remote-debugging-port=${PORT}`,
      `--user-data-dir=${profileDir}`,
      '--window-size=1440,1000',
      '--no-first-run',
      '--no-default-browser-check',
      '--disable-gpu',
      '--disable-extensions',
      'about:blank',
    ],
    { stdio: 'ignore' },
  )

  let cdp = null
  try {
    await waitFor(async () => {
      const res = await fetch(`http://127.0.0.1:${PORT}/json/version`)
      return res.ok
    }, 20000)

    const tabRes = await fetch(`http://127.0.0.1:${PORT}/json/new?about:blank`, { method: 'PUT' })
    const tab = await tabRes.json()
    cdp = new Cdp(tab.webSocketDebuggerUrl)
    await cdp.send('Page.enable')
    await cdp.send('Runtime.enable')
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width: 1440,
      height: 1000,
      deviceScaleFactor: 1,
      mobile: false,
    })

    async function goto(url, waitText) {
      await cdp.send('Page.navigate', { url })
      await sleep(600)
      if (waitText) {
        await waitFor(() => cdp.eval(`document.body.innerText.includes(${JSON.stringify(waitText)})`), 15000)
      }
      await sleep(800)
    }

    async function capture(fileName) {
      const metrics = await cdp.send('Page.getLayoutMetrics')
      const size = metrics.cssContentSize
      const height = Math.min(Math.max(size.height, 900), 8000)
      const shot = await cdp.send('Page.captureScreenshot', {
        format: 'png',
        captureBeyondViewport: true,
        clip: { x: 0, y: 0, width: 1440, height, scale: 1 },
      })
      const target = resolve(PROOF, fileName)
      writeFileSync(target, Buffer.from(shot.data, 'base64'))
      console.log(`已保存截图：${target}（${1440}x${height}）`)
    }

    // 1) 登录页
    await goto(`${BASE}/login`, '登录')
    const password = readAdminPassword()
    if (!password) throw new Error('缺少 ADMIN_PASSWORD')
    const filled = await cdp.eval(`(() => {
      const set = (el, v) => {
        const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
        setter.call(el, v);
        el.dispatchEvent(new Event('input', { bubbles: true }));
      };
      const inputs = document.querySelectorAll('.login-form input');
      if (inputs.length < 2) return 0;
      set(inputs[0], 'admin');
      set(inputs[1], ${JSON.stringify(password)});
      const button = document.querySelector('.login-form button');
      if (!button) return -1;
      button.click();
      return inputs.length;
    })()`)
    if (filled !== 2) throw new Error(`登录表单未填上：${filled}`)
    await waitFor(() => cdp.eval(`location.pathname === '/chat'`), 15000)
    console.log('登录成功，已进入 /chat')

    // 2) 学习闭环页
    await goto(`${BASE}/learning`, '薄弱点识别')
    await sleep(1200)
    const learningText = await cdp.eval('document.body.innerText')
    for (const keyword of ['学习闭环', '闭环总览与下一步', '薄弱点识别', '针对性复习任务', '统一学习记录']) {
      if (!learningText.includes(keyword)) throw new Error(`学习闭环页缺少内容：${keyword}`)
    }
    await capture('learning-loop-page.png')

    // 3) 从学习闭环页点第一个薄弱考点的练习链接，验证定向练习跳转
    const clicked = await cdp.eval(`(() => {
      const link = document.querySelector('.weak-actions a');
      if (!link) return '';
      link.click();
      return link.getAttribute('href') || '';
    })()`)
    if (clicked) {
      await waitFor(() => cdp.eval(`location.pathname === '/quiz'`), 15000)
      await sleep(1500)
      const quizText = await cdp.eval('document.body.innerText')
      console.log(`已跳转定向练习：${clicked}；页面包含考点筛选：${quizText.includes('考点')}`)
      await capture('quiz-targeted-practice.png')
    } else {
      console.log('当前薄弱章节没有薄弱考点链接（真实数据里可能已掌握），跳过定向练习截图')
    }

    const errors = cdp.consoleErrors.filter((item) => !item.includes('favicon'))
    if (errors.length) {
      console.log('页面控制台错误：')
      for (const error of errors) console.log(` - ${error}`)
      process.exitCode = 1
    } else {
      console.log('页面控制台无报错')
    }
  } finally {
    cdp?.close()
    child.kill()
    await sleep(500)
    rmSync(profileDir, { recursive: true, force: true })
  }
}

main().catch((error) => {
  console.error('截图失败：', error)
  process.exitCode = 1
})
