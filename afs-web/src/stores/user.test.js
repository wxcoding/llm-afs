import { describe, expect, it, beforeEach, vi, afterEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useUserStore } from './user'

describe('user store — localStorage 持久化 + getters + actions', () => {
  beforeEach(() => {
    // jsdom 每测隔离 localStorage
    localStorage.clear()
    setActivePinia(createPinia())
  })

  it('setUser 写入 state 和 localStorage', () => {
    const store = useUserStore()
    store.setUser({ id: 42, username: 'alice', role: 'user', nickname: 'A' })

    expect(store.user).toEqual({ id: 42, username: 'alice', role: 'user', nickname: 'A' })
    expect(JSON.parse(localStorage.getItem('user'))).toEqual({ id: 42, username: 'alice', role: 'user', nickname: 'A' })
  })

  it('setToken 写入 state 和 localStorage', () => {
    const store = useUserStore()
    store.setToken('my-secret-token')

    expect(store.token).toBe('my-secret-token')
    expect(localStorage.getItem('token')).toBe('"my-secret-token"') // JSON.stringify 包裹
  })

  it('setUser + setToken 之后 isLoggedIn 为 true', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'x', role: 'user' })
    store.setToken('tk')
    expect(store.isLoggedIn).toBe(true)
  })

  it('仅有 user 无 token 时 isLoggedIn 为 false', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'x', role: 'user' })
    expect(store.isLoggedIn).toBe(false)
  })

  it('仅有 token 无 user 时 isLoggedIn 为 false', () => {
    const store = useUserStore()
    store.setToken('tk')
    expect(store.isLoggedIn).toBe(false)
  })

  it('isAdmin 只认 role === "admin"', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'x', role: 'admin' })
    store.setToken('tk')
    expect(store.isAdmin).toBe(true)

    store.setUser({ id: 1, username: 'x', role: 'user' })
    expect(store.isAdmin).toBe(false)
  })

  it('userId 取 state.user.id，user 为空时返回 null', () => {
    const store = useUserStore()
    expect(store.userId).toBeNull()
    store.setUser({ id: 99, username: 'x', role: 'user' })
    expect(store.userId).toBe(99)
  })

  it('displayName 优先 nickname，fallback username', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'u1', role: 'user', nickname: '小一' })
    expect(store.displayName).toBe('小一')

    store.setUser({ id: 1, username: 'u2', role: 'user' }) // 无 nickname
    expect(store.displayName).toBe('u2')
  })

  it('updateUser 部分更新并持久化', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'u', role: 'user', nickname: '旧' })
    store.updateUser({ nickname: '新' })
    expect(store.user.nickname).toBe('新')
    expect(JSON.parse(localStorage.getItem('user')).nickname).toBe('新')
  })

  it('updateUser 在 user 为 null 时无操作（guard）', () => {
    const store = useUserStore()
    store.updateUser({ nickname: 'x' }) // 无 user，不应报错
    expect(store.user).toBeNull()
  })

  it('clearUser 清空 state 和 localStorage', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'u', role: 'user' })
    store.setToken('tk')
    store.clearUser()

    expect(store.user).toBeNull()
    expect(store.token).toBe('')
    expect(localStorage.getItem('user')).toBeNull()
    expect(localStorage.getItem('token')).toBeNull()
    expect(store.isLoggedIn).toBe(false)
  })

  it('store 初始化时从 localStorage 恢复（持久化验证）', () => {
    localStorage.setItem('user', JSON.stringify({ id: 7, username: 'persisted', role: 'admin' }))
    localStorage.setItem('token', JSON.stringify('persisted-token'))

    // 新建 pinia 让 store 重新初始化
    setActivePinia(createPinia())
    const store = useUserStore()
    expect(store.user).toEqual({ id: 7, username: 'persisted', role: 'admin' })
    expect(store.token).toBe('persisted-token')
    expect(store.isLoggedIn).toBe(true)
    expect(store.isAdmin).toBe(true)
  })
})
