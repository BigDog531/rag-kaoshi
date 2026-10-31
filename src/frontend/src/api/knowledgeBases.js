import http from './http'

export async function listKnowledgeBases() {
  const { data } = await http.get('/knowledge-bases')
  return data
}

export async function createKnowledgeBase(name, description) {
  const { data } = await http.post('/knowledge-bases', { name, description })
  return data
}
