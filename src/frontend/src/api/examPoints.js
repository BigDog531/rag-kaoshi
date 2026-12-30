import http from './http'

/** 列出某知识库的结构化考点（重要度 / 题型）。 */
export async function listExamPoints(knowledgeBaseId) {
  const { data } = await http.get('/exam-points', { params: { knowledgeBaseId } })
  return data
}

/** CSV 导入：列顺序「章节路径,考点,重要度,题型」，重复考点按章节+考点名覆盖。 */
export async function importExamPoints(knowledgeBaseId, file) {
  const form = new FormData()
  form.append('file', file)
  const { data } = await http.post('/exam-points/import', form, {
    params: { knowledgeBaseId },
    timeout: 60_000,
  })
  return data
}

export async function deleteExamPoint(id) {
  await http.delete(`/exam-points/${id}`)
}

/** 单条新增考点：同一章节同名考点重复会返回 409。 */
export async function createExamPoint(payload) {
  const { data } = await http.post('/exam-points', payload)
  return data
}

/** 单条编辑考点：只改章节路径、考点名、重要度与题型，不改知识库归属。 */
export async function updateExamPoint(id, payload) {
  const { data } = await http.put(`/exam-points/${id}`, payload)
  return data
}

/** 清空某库全部考点，返回删除条数。 */
export async function deleteAllExamPoints(knowledgeBaseId) {
  const { data } = await http.delete('/exam-points', { params: { knowledgeBaseId } })
  return data
}
