import http from './http'

/** 规则拆三栏：不调模型，返回结果供页面展示并允许手动修改。 */
export async function splitInput(text) {
  const { data } = await http.post('/analysis/split', { text }, { timeout: 15_000 })
  return data
}

/** 同步分析：一次真实模型调用，页面单独放宽超时。 */
export async function analyze(payload) {
  const { data } = await http.post('/analysis', payload, { timeout: 120_000 })
  return data
}

/** 勾选确认后才写薄弱点；重复确认是幂等的。 */
export async function confirmAnalysis(analysisId, itemIndexes) {
  const { data } = await http.post(
    `/analysis/${analysisId}/confirm`,
    { itemIndexes },
    { timeout: 15_000 },
  )
  return data
}

/** 最近分析：分页 + 可选按知识库过滤（不传 knowledgeBaseId 表示全部）。 */
export async function listAnalysisHistory({ knowledgeBaseId, page = 1, size = 10 } = {}) {
  const params = { page, size }
  if (knowledgeBaseId) params.knowledgeBaseId = knowledgeBaseId
  const { data } = await http.get('/analysis', { params })
  return data
}

/** 单条分析详情：原始输入、分析结果、已确认薄弱点快照。 */
export async function getAnalysisDetail(analysisId) {
  const { data } = await http.get(`/analysis/${analysisId}`)
  return data
}

/** 删除一条分析历史（不回收已写入的薄弱点）。 */
export async function deleteAnalysis(analysisId) {
  await http.delete(`/analysis/${analysisId}`)
}
