import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { useVectorStatusPolling } from './useVectorStatusPolling'

describe('useVectorStatusPolling', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  // knowledge 模式：isInProgress=false 时 start() 不创建定时器
  it('knowledge 模式：isInProgress=false 时 start() 不排定时器', () => {
    const isInProgress = ref(false)
    const loadList = vi.fn()
    const loadVectorStats = vi.fn()

    const { start } = useVectorStatusPolling({
      mode: 'knowledge',
      loadList,
      loadVectorStats,
      isInProgress
    })

    start()
    expect(vi.getTimerCount()).toBe(0)
  })

  // knowledge 模式：isInProgress=true 时 start() 排定时器
  it('knowledge 模式：isInProgress=true 时 start() 排定时器', () => {
    const isInProgress = ref(true)
    const loadList = vi.fn()
    const loadVectorStats = vi.fn()

    const { start } = useVectorStatusPolling({
      mode: 'knowledge',
      loadList,
      loadVectorStats,
      isInProgress
    })

    start()
    expect(vi.getTimerCount()).toBe(1)
  })

  // knowledge 模式：loadList 后进度结束则停止，不再递归排期
  it('knowledge 模式：loadList 后进度结束则停止，不再递归排期', async () => {
    let inProgress = true
    const isInProgress = ref(true)
    const loadList = vi.fn(async () => {
      // 模拟向量化完成，进度归零
      inProgress = false
      isInProgress.value = false
    })
    const loadVectorStats = vi.fn()

    const { start } = useVectorStatusPolling({
      mode: 'knowledge',
      loadList,
      loadVectorStats,
      isInProgress
    })

    start()
    // 3 秒后触发第一次
    await vi.advanceTimersByTimeAsync(3000)
    expect(loadList).toHaveBeenCalledTimes(1)
    // 此时进度已结束，不应再排下一次定时器
    await vi.advanceTimersByTimeAsync(6000)
    expect(loadList).toHaveBeenCalledTimes(1)
  })

  // cases 模式：isInProgress 对象 pending=0 processing=0 时 start() 不排定时器
  it('cases 模式：pending=0 processing=0 时 start() 不排定时器', () => {
    const vectorStats = ref({ pending: 0, processing: 0, success: 5, failed: 0 })
    const loadVectorStats = vi.fn()

    const { start } = useVectorStatusPolling({
      mode: 'cases',
      loadVectorStats,
      isInProgress: vectorStats
    })

    start()
    expect(vi.getTimerCount()).toBe(0)
  })

  // cases 模式：pending>0 时 start() 排定时器
  it('cases 模式：pending>0 时 start() 排定时器', () => {
    const vectorStats = ref({ pending: 3, processing: 0, success: 5, failed: 0 })
    const loadVectorStats = vi.fn()

    const { start } = useVectorStatusPolling({
      mode: 'cases',
      loadVectorStats,
      isInProgress: vectorStats
    })

    start()
    // cases 模式会排 2 个定时器（interval + 60s fallback）
    expect(vi.getTimerCount()).toBe(2)
  })
})
