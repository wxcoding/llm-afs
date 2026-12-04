import request from '@/utils/request'

export const getAllCases = () => {
  return request.get('/cases')
}

export const getCasesByType = (type) => {
  return request.get('/cases', { params: { type } })
}

export const getCaseById = (id) => {
  return request.get(`/cases/${id}`)
}

export const addCase = (data) => {
  return request.post('/cases', data)
}

export const updateCase = (id, data) => {
  return request.put(`/cases/${id}`, data)
}

export const deleteCase = (id) => {
  return request.delete(`/cases/${id}`)
}

export const getVectorStatusStats = () => {
  return request.get('/cases/vector-status')
}

// ==================== 审核流程 ====================

export const submitCaseAudit = (data) => {
  // 后端使用 @RequestParam 接收，需以查询参数提交
  return request.post('/cases/audit/submit', null, { params: data })
}

export const getPendingCaseAudits = () => {
  return request.get('/cases/audit/pending')
}

export const approveCaseAudit = (auditId, auditUserId, comment) => {
  return request.post(`/cases/audit/${auditId}/approve`, null, { params: { auditUserId, comment } })
}

export const rejectCaseAudit = (auditId, auditUserId, comment) => {
  return request.post(`/cases/audit/${auditId}/reject`, null, { params: { auditUserId, comment } })
}
