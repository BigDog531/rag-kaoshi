/**
 * 全功能验收公共库：HTTP 客户端（Cookie + CSRF）、数据库快照与清理、断言记录。
 */
import { spawnSync } from 'node:child_process'
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

export const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
export const BASE = process.env.E2E_BASE || 'http://localhost:8081'
export const FIXTURES = resolve(ROOT, 'docs/proof/acceptance-20261228/fixtures')
export const OUT_DIR = resolve(ROOT, 'docs/proof/acceptance-20261228')

export function readAdminPassword() {
  if (process.env.ADMIN_PASSWORD) return process.env.ADMIN_PASSWORD
  const env = readFileSync(resolve(ROOT, '.env'), 'utf8')
  const line = env.split(/\r?\n/).find((row) => row.startsWith('ADMIN_PASSWORD='))
  return line ? line.slice('ADMIN_PASSWORD='.length).trim() : ''
}

export function sql(query) {
  const result = spawnSync(
    'docker',
    ['exec', '-i', 'kaoyan-rag-db', 'psql', '-q', '-U', 'kaoyan', '-d', 'kaoyan_rag', '-v', 'ON_ERROR_STOP=1', '-tAc', query],
    { encoding: 'utf8' },
  )
  if (result.status !== 0) {
    throw new Error(`psql failed: ${result.stderr || result.stdout}`)
  }
  return result.stdout.trim()
}

export function snapshot() {
  return JSON.parse(
    sql(`SELECT json_build_object(
      'app_user', (SELECT count(*) FROM app_user),
      'knowledge_base', (SELECT count(*) FROM knowledge_base),
      'document', (SELECT count(*) FROM document),
      'chunk', (SELECT count(*) FROM chunk),
      'quiz_question', (SELECT count(*) FROM quiz_question),
      'quiz_record', (SELECT count(*) FROM quiz_record),
      'weak_point', (SELECT count(*) FROM weak_point),
      'exam_point', (SELECT count(*) FROM exam_point),
      'review_task', (SELECT count(*) FROM review_task),
      'analysis_record', (SELECT count(*) FROM analysis_record),
      'chat_session', (SELECT count(*) FROM chat_session),
      'chat_message', (SELECT count(*) FROM chat_message),
      'user_llm_config', (SELECT count(*) FROM user_llm_config),
      'llm_model_profile', (SELECT count(*) FROM llm_model_profile),
      'llm_usage', (SELECT count(*) FROM llm_usage),
      'eval_dataset', (SELECT count(*) FROM eval_dataset),
      'eval_run', (SELECT count(*) FROM eval_run),
      'eval_result', (SELECT count(*) FROM eval_result),
      'user_session', (SELECT count(*) FROM user_session)
    )`),
  )
}

export class Client {
  constructor(base = BASE) {
    this.base = base
    this.cookies = new Map()
  }

  storeCookies(res) {
    const list = res.headers.getSetCookie ? res.headers.getSetCookie() : []
    for (const raw of list) {
      const pair = raw.split(';')[0]
      const idx = pair.indexOf('=')
      if (idx <= 0) continue
      const name = pair.slice(0, idx).trim()
      const value = pair.slice(idx + 1).trim()
      if (value === '') this.cookies.delete(name)
      else this.cookies.set(name, value)
    }
  }

  headers(extra = {}, method = 'GET') {
    const headers = { Cookie: [...this.cookies].map(([k, v]) => `${k}=${v}`).join('; '), ...extra }
    if (!['GET', 'HEAD'].includes(method) && !('X-XSRF-TOKEN' in headers)) {
      const xsrf = this.cookies.get('XSRF-TOKEN')
      if (xsrf) headers['X-XSRF-TOKEN'] = decodeURIComponent(xsrf)
    }
    return headers
  }

  async request(method, path, body, extra = {}) {
    const headers = this.headers(extra, method)
    let payload = body
    if (body !== undefined && !(body instanceof FormData) && typeof body !== 'string') {
      headers['Content-Type'] = 'application/json'
      payload = JSON.stringify(body)
    }
    const res = await fetch(this.base + path, { method, headers, body: payload })
    this.storeCookies(res)
    const text = await res.text()
    let data = text
    try {
      data = text ? JSON.parse(text) : null
    } catch {
      // 保留原始文本
    }
    return { status: res.status, data, headers: res.headers, text }
  }

  get(path, extra) { return this.request('GET', path, undefined, extra) }
  post(path, body, extra) { return this.request('POST', path, body, extra) }
  put(path, body, extra) { return this.request('PUT', path, body, extra) }
  delete(path, extra) { return this.request('DELETE', path, undefined, extra) }

  async login(password = readAdminPassword(), username = 'admin') {
    await this.get('/api/auth/me')
    return this.post('/api/auth/login', { username, password })
  }

  async upload(kbId, filePath, field = 'file') {
    const { readFileSync: readBuf } = await import('node:fs')
    const { basename } = await import('node:path')
    const form = new FormData()
    const bytes = readBuf(filePath)
    const blob = new Blob([bytes], { type: 'text/markdown' })
    form.append(field, blob, basename(filePath))
    return this.post(`/api/knowledge-bases/${kbId}/documents`, form)
  }
}

export class Report {
  constructor(title) {
    this.title = title
    this.checks = []
    this.startedAt = new Date().toISOString()
  }

  check(module, name, ok, detail = '') {
    const item = { module, name, ok: !!ok, detail: String(detail ?? '') }
    this.checks.push(item)
    console.log(`${ok ? 'PASS' : 'FAIL'}  [${module}] ${name}${detail ? `  —— ${detail}` : ''}`)
    return item.ok
  }

  note(module, name, detail) {
    this.checks.push({ module, name, ok: null, detail: String(detail ?? '') })
    console.log(`NOTE  [${module}] ${name}  —— ${detail}`)
  }

  save(file) {
    const failed = this.checks.filter((c) => c.ok === false)
    const passed = this.checks.filter((c) => c.ok === true)
    const notes = this.checks.filter((c) => c.ok === null)
    const result = {
      title: this.title,
      startedAt: this.startedAt,
      finishedAt: new Date().toISOString(),
      total: this.checks.length,
      passed: passed.length,
      failed: failed.length,
      notes: notes.length,
      checks: this.checks,
    }
    writeFileSync(file, JSON.stringify(result, null, 2), 'utf8')
    console.log(`\n结果：${passed.length}/${passed.length + failed.length} 通过，失败 ${failed.length}，说明 ${notes.length}`)
    if (failed.length) {
      console.log('失败项：')
      for (const c of failed) console.log(` - [${c.module}] ${c.name}：${c.detail}`)
    }
    return result
  }
}

export function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms))
}

/** 等待异步文档解析到终态，最多 maxMs */
export async function waitDocument(client, docId, maxMs = 45000) {
  const deadline = Date.now() + maxMs
  while (Date.now() < deadline) {
    const res = await client.get(`/api/documents/${docId}`)
    const status = res.data?.status
    if (status === 'INDEXED' || status === 'FAILED') return res.data
    await sleep(800)
  }
  return client.get(`/api/documents/${docId}`).then((r) => r.data)
}

/** 等待异步出题任务终态，最多 maxMs */
export async function waitJob(client, jobId, maxMs = 180000) {
  const deadline = Date.now() + maxMs
  while (Date.now() < deadline) {
    const res = await client.get(`/api/quiz/generate/${jobId}`)
    if (['SUCCEEDED', 'PARTIAL', 'FAILED'].includes(res.data?.status)) return res.data
    await sleep(1500)
  }
  return client.get(`/api/quiz/generate/${jobId}`).then((r) => r.data)
}

/** 清理指定知识库相关全部测试数据（仅限本次验收创建的库） */
export function cleanupKnowledgeBase(kbId) {
  if (!kbId) return
  sql(`DELETE FROM review_task WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM weak_point WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM quiz_record WHERE knowledge_base_id = ${kbId} OR question_id IN (SELECT id FROM quiz_question WHERE knowledge_base_id = ${kbId})`)
  sql(`DELETE FROM quiz_question WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM quiz_generation_job WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM exam_point WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM analysis_record WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM chat_message WHERE session_id IN (SELECT id FROM chat_session WHERE knowledge_base_id = ${kbId})`)
  sql(`DELETE FROM chat_session WHERE knowledge_base_id = ${kbId}`)
  // eval_run / eval_run_profile / eval_result 通过 dataset_id 外键级联删除
  sql(`DELETE FROM eval_dataset WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM chunk WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM document WHERE knowledge_base_id = ${kbId}`)
  sql(`DELETE FROM knowledge_base WHERE id = ${kbId}`)
}
