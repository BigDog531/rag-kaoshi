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
