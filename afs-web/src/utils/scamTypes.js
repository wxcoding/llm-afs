/**
 * 骗术类型配色工具
 * 统一管理各诈骗类型的视觉标识色，避免散落在各页面硬编码。
 */
export const SCAM_TYPE_COLORS = Object.freeze({
  电信诈骗: '#f56c6c',
  网络诈骗: '#e6a23c',
  情感诈骗: '#06b6d4',
  投资诈骗: '#7c6cf5'
})

export const getScamTypeColor = type => SCAM_TYPE_COLORS[type] || '#909399'
