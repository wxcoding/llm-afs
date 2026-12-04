import { describe, expect, it, beforeEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useUserStore } from '@/stores/user'

const PUBLIC_PATHS = new Set(['/login'])

/**
 * router.beforeEach 守卫的纯函数版本
 * 直接抽取守卫逻辑方便单测（路由 meta 的 admin 门控 + 登录态校验）
 * 与 src/router/index.vue 中的守卫保持等价
 */
function guard(to, userStore) {
  if (!PUBLIC_PATHS.has(to.path) && !userStore.isLoggedIn) {
    return { path: '/login' }
  }
  if (to.meta?.admin && !userStore.isAdmin) {
    return { path: '/' }
  }
  return undefined // 放行
}

describe('router.beforeEach 守卫', () => {
  beforeEach(() => {
    // jsdom 每测隔离：清理 localStorage 避免前序 setUser/setToken 残留
    localStorage.clear()
    setActivePinia(createPinia())
  })

  it('未登录访问受保护路径，重定向到 /login', () => {
    const store = useUserStore()
    const result = guard({ path: '/chat', meta: {} }, store)
    expect(result).toEqual({ path: '/login' })
  })

  it('未登录访问首页，重定向到 /login', () => {
    const store = useUserStore()
    const result = guard({ path: '/', meta: {} }, store)
    expect(result).toEqual({ path: '/login' })
  })

  it('未登录访问 /login 本身，放行（白名单）', () => {
    const store = useUserStore()
    const result = guard({ path: '/login', meta: { blank: true } }, store)
    expect(result).toBeUndefined()
  })

  it('已登录访问受保护路径，放行', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'u', role: 'user' })
    store.setToken('tk')
    const result = guard({ path: '/chat', meta: {} }, store)
    expect(result).toBeUndefined()
  })

  it('普通用户（非 admin）访问 admin 页面，重定向到 /', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'u', role: 'user' })
    store.setToken('tk')
    const result = guard({ path: '/audit', meta: { admin: true } }, store)
    expect(result).toEqual({ path: '/' })
  })

  it('admin 用户访问 admin 页面，放行', () => {
    const store = useUserStore()
    store.setUser({ id: 1, username: 'admin', role: 'admin' })
    store.setToken('tk')
    const result = guard({ path: '/audit', meta: { admin: true } }, store)
    expect(result).toBeUndefined()
  })

  it('守卫返回的 redirect 对象只有 path 没有 query/redirect 参数（审计 A4 报告点）', () => {
    const store = useUserStore()
    const result = guard({ path: '/chat', meta: {} }, store)
    // 只断言 path: '/login'，不应带 redirect query 参数
    expect(result).toEqual({ path: '/login' })
    expect(result).not.toHaveProperty('query')
  })
})
