import http from './http'

function kbParams(knowledgeBaseId) {
  return knowledgeBaseId ? { knowledgeBaseId } : {}
}

/** 学习闭环总览：统一学习记录计数、近两周反馈、薄弱章节、任务进度与下一步建议。 */
export async function getLearningOverview(knowledgeBaseId) {
  const { data } = await http.get('/learning/overview', { params: kbParams(knowledgeBaseId) })
  return data
}

/** 薄弱点识别：按章节聚合的答错率、未掌握占比与薄弱分。 */
export async function getWeakChapters(knowledgeBaseId) {
  const { data } = await http.get('/learning/weak-chapters', { params: kbParams(knowledgeBaseId) })
  return data
}

/** 统一学习记录：刷题、分析、问答三类合流，可按类型过滤并分页。 */
export async function getLearningRecords(knowledgeBaseId, type = 'ALL', limit = 20, offset = 0) {
  const params = { limit, offset }
  if (knowledgeBaseId) params.knowledgeBaseId = knowledgeBaseId
  if (type && type !== 'ALL') params.type = type
  const { data } = await http.get('/learning/records', { params })
  return data
}

/** 复习任务列表：进行中在前、已完成在后。 */
export async function listReviewTasks(knowledgeBaseId) {
  const { data } = await http.get('/learning/review-tasks', { params: kbParams(knowledgeBaseId) })
  return data
}

/** 根据未掌握薄弱考点生成针对性复习任务（有题→练习，无题→回看）。 */
export async function generateReviewTasks({ knowledgeBaseId, chapter = null, count = 3 }) {
  const body = { knowledgeBaseId, count }
  if (chapter) body.chapter = chapter
  const { data } = await http.post('/learning/review-tasks/generate', body)
  return data
}

/** 手动完成「回看」类任务；练习类任务只能通过答题自动完成。 */
export async function completeReviewTask(taskId) {
  const { data } = await http.post(`/learning/review-tasks/${taskId}/complete`)
  return data
}
