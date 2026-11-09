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

/** 导出整库备份（zip 二进制）；大包下载放宽超时。 */
export async function exportKnowledgeBase(kbId) {
  try {
    const { data } = await http.get(`/knowledge-bases/${kbId}/export`, {
      responseType: 'blob',
      timeout: 300_000,
    })
    return data
  } catch (e) {
    await normalizeBlobError(e)
    throw e
  }
}

/** 导入备份包；onProgress 接收 0-100 的上传进度。 */
export async function importKnowledgeBase(kbId, file, onProgress) {
  const form = new FormData()
  form.append('file', file)
  const { data } = await http.post(`/knowledge-bases/${kbId}/import`, form, {
    timeout: 300_000,
    onUploadProgress: (event) => {
      if (event.total) onProgress?.(Math.round((event.loaded / event.total) * 100))
    },
  })
  return data
}

/** 二进制响应出错时错误体也是 Blob，转回 JSON 才能复用 errorMessage。 */
async function normalizeBlobError(error) {
  const data = error?.response?.data
  if (data instanceof Blob) {
    const text = await data.text()
    try {
      error.response.data = JSON.parse(text)
    } catch {
      error.response.data = text
    }
  }
}
