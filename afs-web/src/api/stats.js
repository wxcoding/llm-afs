import request from '@/utils/request'

export const getStats = () => {
  return request.get('/stats')
}

export const getMetrics = () => {
  return request.get('/stats/metrics')
}
