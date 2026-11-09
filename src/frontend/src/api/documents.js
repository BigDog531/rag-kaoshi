import http, { csrfToken } from './http'

/**
 * 上传走 XHR：fetch 拿不到上传进度，XHR 的 upload.onprogress 可以。
 * 账号会话走 HttpOnly Cookie，这里手动打开 withCredentials（axios 拦截器管不到原生 XHR）。
 */
export function uploadDocument(kbId, file, onProgress) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('POST', `/api/knowledge-bases/${kbId}/documents`)
    xhr.responseType = 'json'
    xhr.withCredentials = true
    const token = csrfToken()
    if (token) {
      xhr.setRequestHeader('X-XSRF-TOKEN', token)
    }

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && onProgress) {
        onProgress(Math.round((event.loaded / event.total) * 100))
      }
    }

    xhr.onload = () => {
      // 201 = 新文档；200 = 同库同内容复用已有文档
      if (xhr.status === 200 || xhr.status === 201) {
        resolve(xhr.response)
      } else {
        const body = xhr.response
        reject(new Error(body?.message || `上传失败（HTTP ${xhr.status}）`))
      }
    }
    xhr.onerror = () => reject(new Error('网络错误：请确认后端服务已启动'))

    const formData = new FormData()
    formData.append('file', file)
    xhr.send(formData)
  })
}

export async function listDocuments(kbId) {
  const { data } = await http.get(`/knowledge-bases/${kbId}/documents`)
  return data
}

export async function documentStatus(documentId) {
  const { data } = await http.get(`/documents/${documentId}`)
  return data
}

export async function reparseDocument(documentId) {
  await http.post(`/documents/${documentId}/reparse`)
}

export async function deleteDocument(documentId) {
  await http.delete(`/documents/${documentId}`)
}
