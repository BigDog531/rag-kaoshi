import http from './http'

/** 提交异步出题任务；立即返回 jobId，结果靠轮询。 */
export async function generateQuestions({ knowledgeBaseId, count }) {
  const { data } = await http.post(
    '/quiz/generate',
    { knowledgeBaseId, count },
    { timeout: 30_000 },
  )
  return data
}

export async function getGenerationJob(jobId) {
  const { data } = await http.get(`/quiz/generate/${jobId}`)
  return data
}

/** 刷新后恢复轮询：200 返回运行中的任务，204 表示当前没有任务。 */
export async function getRunningJob() {
  const response = await http.get('/quiz/generate/running', {
    validateStatus: (status) => status === 200 || status === 204,
  })
  return response.status === 204 ? null : response.data
}

export async function getOverview(knowledgeBaseId) {
  const { data } = await http.get('/quiz/overview', {
    params: knowledgeBaseId ? { knowledgeBaseId } : {},
  })
  return data
}

/** 到期复习优先，不足补未作答新题；响应刻意不含答案。 */
export async function getPractice(knowledgeBaseId, limit = 10, excludeQuestionIds = []) {
  const params = { limit }
  if (knowledgeBaseId) params.knowledgeBaseId = knowledgeBaseId
  if (excludeQuestionIds.length) params.exclude = excludeQuestionIds.join(',')
  const { data } = await http.get('/quiz/practice', { params })
  return data
}

export async function answerQuestion(questionId, choice) {
  const { data } = await http.post(`/quiz/questions/${questionId}/answer`, { choice })
  return data
}

/** 删除单道题目（作答流水一并删除，薄弱点统计保留）。 */
export async function deleteQuestion(questionId) {
  await http.delete(`/quiz/questions/${questionId}`)
}

export async function listWeakPoints(knowledgeBaseId) {
  const { data } = await http.get('/quiz/weak-points', {
    params: knowledgeBaseId ? { knowledgeBaseId } : {},
  })
  return data
}
