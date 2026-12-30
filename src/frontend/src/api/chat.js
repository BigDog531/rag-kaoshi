import http, { csrfHeaders } from './http'

/**
 * 会话列表：支持 limit / offset 分页加载更多，q 对标题与消息正文做简单模糊搜索。
 * 兼容旧调用 listSessions(kbId, 20)。
 */
export async function listSessions(kbId, options = {}) {
  const opts = typeof options === 'number' ? { limit: options } : options
  const params = new URLSearchParams()
  params.set('limit', String(opts.limit ?? 20))
  if (opts.offset) params.set('offset', String(opts.offset))
  if (opts.q && opts.q.trim()) params.set('q', opts.q.trim())
  const response = await fetch(
    `/api/knowledge-bases/${kbId}/sessions?${params.toString()}`,
    { credentials: 'include' },
  )
  if (!response.ok) {
    throw await readError(response, '加载会话列表失败')
  }
  return response.json()
}

/** 重命名会话：只改标题，越权或不存在返回 404。 */
export async function renameSession(sessionId, title) {
  const { data } = await http.put(`/sessions/${sessionId}`, { title })
  return data
}

export async function listMessages(sessionId) {
  const response = await fetch(`/api/sessions/${sessionId}/messages`, {
    credentials: 'include',
  })
  if (!response.ok) {
    throw await readError(response, '加载历史消息失败')
  }
  return response.json()
}

/** 删除会话及其全部消息（走 axios，自动带登录 Cookie）。 */
export async function deleteSession(sessionId) {
  await http.delete(`/sessions/${sessionId}`)
}

/**
 * POST + SSE：浏览器 EventSource 只支持 GET，所以这里用 fetch 读 ReadableStream 自己解析。
 * 事件协议与后端一致：citations → delta(N) → done，失败时 error。
 */
export async function streamChat({
  kbId,
  question,
  sessionId,
  modelProfileId,
  signal,
  onCitations,
  onDelta,
  onDone,
}) {
  const response = await fetch(`/api/knowledge-bases/${kbId}/chat/stream`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...csrfHeaders() },
    credentials: 'include',
    body: JSON.stringify({
      question,
      sessionId: sessionId ?? null,
      modelProfileId: modelProfileId ?? null,
    }),
    signal,
  })

  // prepare 阶段的校验失败仍返回真实 HTTP 错误码，可直接展示
  if (!response.ok) {
    throw await readError(response, '问答失败')
  }
  if (!response.body) {
    throw new Error('当前浏览器不支持流式响应')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let eventName = 'message'
  let dataLines = []
  let streamError = ''

  const dispatch = () => {
    if (dataLines.length === 0) {
      eventName = 'message'
      return
    }
    const raw = dataLines.join('\n')
    let payload = raw
    try {
      payload = raw ? JSON.parse(raw) : null
    } catch {
      payload = raw
    }
    if (eventName === 'citations' && payload) {
      onCitations?.(payload)
    } else if (eventName === 'delta' && payload !== null) {
      onDelta?.(typeof payload === 'string' ? payload : (payload.text ?? ''))
    } else if (eventName === 'done' && payload) {
      onDone?.(payload)
    } else if (eventName === 'error') {
      streamError = (payload && payload.message) || '问答生成失败'
    }
    eventName = 'message'
    dataLines = []
  }

  try {
    for (;;) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })

      let newline
      while ((newline = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, newline).replace(/\r$/, '')
        buffer = buffer.slice(newline + 1)
        if (line === '') {
          dispatch()
        } else if (line.startsWith('event:')) {
          eventName = line.slice(6).trim()
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).replace(/^ /, ''))
        }
        // 以 ':' 开头的注释行直接忽略
      }
    }
    if (dataLines.length > 0) dispatch()
  } finally {
    reader.cancel().catch(() => {})
  }

  if (streamError) {
    throw new Error(streamError)
  }
}

/** 统一成带 HTTP 状态码的 Error，调用方据此区分「未登录」「没配 Key」等情况。 */
async function readError(response, fallback) {
  let message = ''
  try {
    const body = await response.json()
    if (body?.message) message = body.message
  } catch {
    // 非 JSON 响应：退回状态码
  }
  const error = new Error(message || `${fallback}（HTTP ${response.status}）`)
  error.status = response.status
  return error
}
