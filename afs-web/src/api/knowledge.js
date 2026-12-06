import request from '@/utils/request'

// ==================== 基础 CRUD ====================

export const getAllKnowledge = () => {
  return request.get('/knowledge')
}

export const getKnowledgePage = (params) => {
  return request.get('/knowledge/page', { params })
}

export const getKnowledgeByCategory = (category) => {
  return request.get('/knowledge', { params: { category } })
}

export const searchKnowledge = (keyword) => {
  return request.get('/knowledge', { params: { keyword } })
}

export const addKnowledge = (data) => {
  return request.post('/knowledge', data)
}

export const updateKnowledge = (id, data) => {
  return request.put(`/knowledge/${id}`, data)
}

export const deleteKnowledge = (id) => {
  return request.delete(`/knowledge/${id}`)
}

// ==================== 搜索与向量同步 ====================

export const getVectorStatusStats = () => {
  return request.get('/knowledge/vector-status')
}

export const semanticSearch = (query, topK = 5, sourceType = 'knowledge', caseType) => {
  const params = { query, topK, sourceType }
  if (caseType) params.caseType = caseType
  return request.get('/knowledge/search/semantic', { params })
}

// ==================== 文档上传 ====================

export const uploadDocument = (file, category, title) => {
  const formData = new FormData()
  formData.append('file', file)
  if (category) formData.append('category', category)
  if (title) formData.append('title', title)
  return request.post('/knowledge/upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

// ==================== 审核流程 ====================

export const submitForAudit = (data) => {
  return request.post('/knowledge/audit/submit', data)
}

export const getPendingAudits = () => {
  return request.get('/knowledge/audit/pending')
}

export const approveAudit = (auditId, comment) => {
  return request.post(`/knowledge/audit/${auditId}/approve`, null, { params: { comment } })
}

export const rejectAudit = (auditId, comment) => {
  return request.post(`/knowledge/audit/${auditId}/reject`, null, { params: { comment } })
}
