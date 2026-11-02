import http from './http'

export async function listKnowledgeBases() {
  const { data } = await http.get('/knowledge-bases')
  return data
}

export async function createKnowledgeBase(name, description) {
  const { data } = await http.post('/knowledge-bases', { name, description })
  return data
}

export async function updateKnowledgeBase(kbId, name, description) {
  const { data } = await http.put(`/knowledge-bases/${kbId}`, { name, description })
  return data
}

/** 删除知识库：后端会连带删文档、分块、会话历史与上传文件，不可恢复。 */
export async function deleteKnowledgeBase(kbId) {
  await http.delete(`/knowledge-bases/${kbId}`)
}
