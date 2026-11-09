import http from './http'

/** 登录成功后后端通过 HttpOnly Cookie 维持会话，前端不保留 token。 */
export async function login(username, password) {
  const { data } = await http.post('/auth/login', { username, password })
  return data
}

export async function logout() {
  await http.post('/auth/logout')
}

/** 当前登录用户；未登录时后端返回 401。 */
export async function fetchMe() {
  const { data } = await http.get('/auth/me')
  return data
}
