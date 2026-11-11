import http from './http'

/** 评测集：创建后不可改题，同名再建由后端自动 version+1。 */
export async function listDatasets() {
  const { data } = await http.get('/eval/datasets')
  return data
}

export async function createDataset({ name, knowledgeBaseId, cases }) {
  const { data } = await http.post('/eval/datasets', { name, knowledgeBaseId, cases })
  return data
}

/** CSV 导入：file 为浏览器 File，列顺序「问题,参考答案,章节」。 */
export async function importDataset({ file, knowledgeBaseId, name }) {
  const form = new FormData()
  form.append('file', file)
  form.append('knowledgeBaseId', String(knowledgeBaseId))
  if (name) form.append('name', name)
  const { data } = await http.post('/eval/datasets/import', form, { timeout: 60_000 })
  return data
}

export async function listRuns(limit = 20) {
  const { data } = await http.get('/eval/runs', { params: { limit } })
  return data
}

export async function startRun({ datasetId, profileIds }) {
  const { data } = await http.post('/eval/runs', { datasetId, profileIds }, { timeout: 30_000 })
  return data
}

export async function getRun(id) {
  const { data } = await http.get(`/eval/runs/${id}`)
  return data
}

export async function listResults(id) {
  const { data } = await http.get(`/eval/runs/${id}/results`)
  return data
}

export async function scoreResult(id, { score, note }) {
  await http.put(`/eval/results/${id}/score`, { score, note })
}

/** 触发 LLM 自动评分；返回 RUNNING 状态，前端轮询 getRun 等结果。 */
export async function autoScoreRun(id) {
  const { data } = await http.post(`/eval/runs/${id}/auto-score`, null, { timeout: 30_000 })
  return data
}

/** 浏览器直接下载，后端返回 UTF-8 BOM 的 CSV。 */
export function exportUrl(id) {
  return `/api/eval/runs/${id}/export`
}
