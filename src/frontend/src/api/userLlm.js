import http from './http'

/** 个人大模型配置：响应只含掩码，永远拿不到明文 Key。 */
export async function getSettings() {
  const { data } = await http.get('/llm/settings')
  return data
}

/** apiKey 留空表示保留已保存的 Key，只更新 provider/baseUrl/model。 */
export async function saveSettings({ provider, baseUrl, model, apiKey }) {
  const { data } = await http.put('/llm/settings', { provider, baseUrl, model, apiKey })
  return data
}

export async function clearSettings() {
  await http.delete('/llm/settings')
}

/** 测试连接：用已保存的配置实际调一次模型，不查资料。 */
export async function testChat(prompt = '你好') {
  const { data } = await http.post('/llm/chat', { prompt }, { timeout: 120_000 })
  return data
}

/** 多模型档案：一个账号可以存多套「厂商 + 模型 + Key + 价格」。 */
export async function listProfiles() {
  const { data } = await http.get('/llm/models')
  return data
}

export async function createProfile(payload) {
  // 后端保存前会真实探活，最多等 8 秒，这里给足时间
  const { data } = await http.post('/llm/models', payload, { timeout: 30_000 })
  return data
}

/** apiKey 留空表示保留原 Key，只改其他字段。 */
export async function updateProfile(id, payload) {
  const { data } = await http.put(`/llm/models/${id}`, payload, { timeout: 30_000 })
  return data
}

export async function deleteProfile(id) {
  await http.delete(`/llm/models/${id}`)
}

export async function setDefaultProfile(id) {
  const { data } = await http.put(`/llm/models/${id}/default`)
  return data
}
