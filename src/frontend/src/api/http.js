import axios from 'axios'

const http = axios.create({ baseURL: '/api', timeout: 60_000, withCredentials: true })

let unauthorizedHandler = null

/** 读普通 Cookie；会话 Cookie 是 HttpOnly，JS 只能读到 CSRF token。 */
function readCookie(name) {
  const prefix = `${name}=`
  const row = document.cookie.split('; ').find((item) => item.startsWith(prefix))
  return row ? decodeURIComponent(row.slice(prefix.length)) : ''
}

export function csrfToken() {
  return readCookie('XSRF-TOKEN')
}

/** 给 fetch / XHR 这类不经过 axios 的写请求复用。 */
export function csrfHeaders() {
  const token = csrfToken()
  return token ? { 'X-XSRF-TOKEN': token } : {}
}

// 所有写请求自动带 CSRF 头；登录接口服务端豁免，不读 token 也不影响
http.interceptors.request.use((config) => {
  const method = (config.method || 'get').toUpperCase()
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    const token = csrfToken()
    if (token) {
      config.headers['X-XSRF-TOKEN'] = token
    }
  }
  return config
})

/** 由 router 注册：任意请求返回 401 时统一处理（清空登录态并跳登录页）。 */
export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = typeof handler === 'function' ? handler : null
}

http.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error?.response?.status === 401) {
      unauthorizedHandler?.(error)
    }
    return Promise.reject(error)
  },
)

/** 把 axios / fetch 的各类错误统一成一句可直接展示的中文。 */
export function errorMessage(error, fallback = '请求失败') {
  if (error?.response) {
    const body = error.response.data
    // Nginx 的 413 等错误会返回 HTML 页面，直接展示会把整段标签糊到界面上
    if (typeof body === 'string' && body.trim() && !body.trim().startsWith('<')) return body
    if (body?.message) return body.message
    if (body?.error) return body.error
    if (error.response.status === 413) {
      return '文件过大：普通文档上限 20MB，备份包上限 200MB'
    }
    return `${fallback}（HTTP ${error.response.status}）`
  }
  if (error?.code === 'ERR_NETWORK') {
    return '网络错误：请确认后端服务已启动'
  }
  return error?.message || fallback
}

export default http
