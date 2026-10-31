import axios from 'axios'

/** 写入口令：只存在浏览器 localStorage，随写操作请求头 X-Upload-Token 发送。 */
export const WRITE_TOKEN_KEY = 'kaoyan-rag-write-token'

export function getWriteToken() {
  try {
    return localStorage.getItem(WRITE_TOKEN_KEY) ?? ''
  } catch {
    return ''
  }
}

export function setWriteToken(token) {
  const value = (token ?? '').trim()
  try {
    if (value) localStorage.setItem(WRITE_TOKEN_KEY, value)
    else localStorage.removeItem(WRITE_TOKEN_KEY)
  } catch {
    // 隐私模式等场景 localStorage 不可用：口令只对当前页面有效
  }
}

const http = axios.create({ baseURL: '/api', timeout: 60_000 })

http.interceptors.request.use((config) => {
  const token = getWriteToken()
  if (token) {
    config.headers['X-Upload-Token'] = token
  }
  return config
})

/** 把 axios / fetch 的各类错误统一成一句可直接展示的中文。 */
export function errorMessage(error, fallback = '请求失败') {
  if (error?.response) {
    const body = error.response.data
    if (typeof body === 'string' && body.trim()) return body
    if (body?.message) return body.message
    if (body?.error) return body.error
    return `${fallback}（HTTP ${error.response.status}）`
  }
  if (error?.code === 'ERR_NETWORK') {
    return '网络错误：请确认后端服务已启动'
  }
  return error?.message || fallback
}

export default http
