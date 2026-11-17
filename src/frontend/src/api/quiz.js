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

export async function getOverview(knowledgeBaseId) {
  const { data } = await http.get('/quiz/overview', { params: { knowledgeBaseId } })
  return data
}

/** 到期复习优先，不足补未作答新题；响应刻意不含答案。 */
export async function getPractice(knowledgeBaseId, limit = 10) {
  const { data } = await http.get('/quiz/practice', {
    params: { knowledgeBaseId, limit },
  })
  return data
}

export async function answerQuestion(questionId, choice) {
  const { data } = await http.post(`/quiz/questions/${questionId}/answer`, { choice })
  return data
}

export async function listWeakPoints(knowledgeBaseId) {
  const { data } = await http.get('/quiz/weak-points', {
    params: knowledgeBaseId ? { knowledgeBaseId } : {},
  })
  return data
}
