import http from './http'

export async function listUsers() {
  const { data } = await http.get('/admin/users')
  return data
}

/** 新建账号：用户名 3-32 位小写字母/数字/下划线/短横线，密码 8-72 字节。 */
export async function createUser(username, password, displayName) {
  const { data } = await http.post('/admin/users', { username, password, displayName })
  return data
}

export async function resetPassword(userId, password) {
  await http.put(`/admin/users/${userId}/password`, { password })
}

/** status 只能是 ACTIVE / DISABLED；停用会同时失效该用户的全部会话。 */
export async function updateStatus(userId, status) {
  await http.put(`/admin/users/${userId}/status`, { status })
}
