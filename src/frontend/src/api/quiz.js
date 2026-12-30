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

/**
 * 到期复习优先，不足补未作答新题；响应刻意不含答案。
 * options 可带 subject / chapter / tag / mode('smart'|'wrong')，空值不传。
 */
export async function getPractice(
  knowledgeBaseId,
  limit = 10,
  excludeQuestionIds = [],
  options = {},
) {
  const params = { limit }
  if (knowledgeBaseId) params.knowledgeBaseId = knowledgeBaseId
  if (excludeQuestionIds.length) params.exclude = excludeQuestionIds.join(',')
  if (options.subject) params.subject = options.subject
  if (options.chapter) params.chapter = options.chapter
  if (options.tag) params.tag = options.tag
  if (options.mode && options.mode !== 'smart') params.mode = options.mode
  const { data } = await http.get('/quiz/practice', { params })
  return data
}

export async function answerQuestion(questionId, choice, elapsedMs) {
  const body = { choice }
  if (Number.isFinite(elapsedMs) && elapsedMs >= 0) body.elapsedMs = Math.round(elapsedMs)
  const { data } = await http.post(`/quiz/questions/${questionId}/answer`, body)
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

/** 科目 → 章节 → 考点标签的筛选树，只包含当前范围下有题目的项。 */
export async function getFacets(knowledgeBaseId) {
  const { data } = await http.get('/quiz/facets', {
    params: knowledgeBaseId ? { knowledgeBaseId } : {},
  })
  return data
}

/** 错题本：每题只看最近一次作答，最近答错才在列表里；含答案与解析。 */
export async function getWrongQuestions(knowledgeBaseId, filters = {}, limit = 20, offset = 0) {
  const params = { limit, offset }
  if (knowledgeBaseId) params.knowledgeBaseId = knowledgeBaseId
  if (filters.subject) params.subject = filters.subject
  if (filters.chapter) params.chapter = filters.chapter
  if (filters.tag) params.tag = filters.tag
  const { data } = await http.get('/quiz/wrong-questions', { params })
  return data
}

/** 作答历史：分页 + 正确率与平均用时统计。 */
export async function getHistory(knowledgeBaseId, filters = {}, page = 1, size = 20) {
  const params = { page, size }
  if (knowledgeBaseId) params.knowledgeBaseId = knowledgeBaseId
  if (filters.subject) params.subject = filters.subject
  if (filters.chapter) params.chapter = filters.chapter
  if (filters.tag) params.tag = filters.tag
  const { data } = await http.get('/quiz/history', { params })
  return data
}
