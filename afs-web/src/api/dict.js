import request from '@/utils/request'

export const getDictTypes = () => {
  return request.get('/sys/dict/types')
}

export const getDictItems = (dictCode) => {
  return request.get(`/sys/dict/${dictCode}`)
}

export const addDictType = (data) => {
  return request.post('/sys/dict/type', data)
}

export const addDictItem = (data) => {
  return request.post('/sys/dict/item', data)
}

export const updateDictItem = (id, data) => {
  return request.put(`/sys/dict/item/${id}`, data)
}

export const deleteDictItem = (id) => {
  return request.delete(`/sys/dict/item/${id}`)
}
