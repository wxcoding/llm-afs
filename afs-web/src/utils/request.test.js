import { describe, expect, it, vi } from 'vitest'

// ---- mock 隔离 ----
// vi.mock factory 会被 hoisted 到文件顶部，用 vi.hoisted 让 mock 变量在 hoisted 位置初始化
const { mockClearUser, mockPush, mockWarning, mockError } = vi.hoisted(() => ({
  mockClearUser: vi.fn(),
  mockPush: vi.fn(),
  mockWarning: vi.fn(),
  mockError: vi.fn()
}))

vi.mock('element-plus', () => ({
  ElMessage: { warning: mockWarning, error: mockError, success: vi.fn(), info: vi.fn() }
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => ({ clearUser: mockClearUser })
}))

vi.mock('@/router', () => ({
  default: { push: mockPush }
}))

import { handleAuthExpired } from './request'

describe('request.js — handleAuthExpired 共享鉴权过期处理', () => {
  it('清用户态 + 用后端消息提示 + 跳 /login', () => {
    handleAuthExpired('请先登录')

    expect(mockClearUser).toHaveBeenCalledTimes(1)
    expect(mockWarning).toHaveBeenCalledWith('请先登录')
    expect(mockPush).toHaveBeenCalledWith('/login')
  })

  it('后端无消息时用默认文案', () => {
    handleAuthExpired('')

    expect(mockWarning).toHaveBeenCalledWith('登录已过期，请重新登录')
    expect(mockPush).toHaveBeenCalledWith('/login')
  })

  it('传 null/undefined 也走默认文案（空值兼容）', () => {
    handleAuthExpired(null)
    expect(mockWarning).toHaveBeenCalledWith('登录已过期，请重新登录')

    vi.clearAllMocks()
    handleAuthExpired(undefined)
    expect(mockWarning).toHaveBeenCalledWith('登录已过期，请重新登录')
  })
})
