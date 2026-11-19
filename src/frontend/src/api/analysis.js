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
