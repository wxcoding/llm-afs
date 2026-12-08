import request from '@/utils/request'

export const getStats = () => {
  return request.get('/stats')
}

export const getPublicStats = () => {
  return request.get('/stats/public')
}

export const getMetrics = () => {
  return request.get('/monitor/metrics')
}
