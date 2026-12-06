import { onBeforeUnmount } from 'vue'

/**
 * 向量化状态轮询：列表中存在待处理/处理中的向量化任务时，周期性静默刷新统计。
 *
 * 两页面行为差异：
 * - knowledge 页：列表数据自身也会因向量化状态变化（ACTIVE→...），用单次 setTimeout 调度，
 *   每次刷新会重新判断是否继续调度；onBeforeUnmount 清理。
 * - cases 页：独立轮询 vectorStats 计数，不驱动列表刷新；用 setInterval 3s 刷新，
 *   pending+processing 归零后自动停止；带 60s 兜底 timeout 防止定时器泄漏。
 *
 * @param {Object} params
 * @param {'knowledge' | 'cases'} params.mode   页面模式
 * @param {Function} params.loadVectorStats      加载统计：knowledge 调 knowledgeApi.getVectorStatusStats，cases 调 casesApi.getVectorStatusStats
 * @param {Function} [params.loadList]           仅 knowledge：同时刷新列表数据
 * @param {import('vue').Ref<{ pending: number, processing: number }> | Function} params.isInProgress
 *   - knowledge：computed(() => list.some(x => x.status === 'ACTIVE' && isVectorStatusInProgress(x.vectorStatus)))
 *   - cases：vectorStats ref（结构 { pending, processing, success, failed }），轮询看 pending+processing 是否归零
 */
export function useVectorStatusPolling({ mode, loadVectorStats, loadList, isInProgress }) {
  let timer1 = null
  let timer2 = null

  /** 启动或重置轮询（组件 mount 后调用一次） */
  const start = () => {
    stop()

    // 无待处理项时不排定时器，消除「每次刷新页面都空转 60 秒」的根因
    if (!readIsInProgress()) {
      return
    }

    if (mode === 'cases') {
      // cases：3s interval + 60s fallback；pending/processing 双零后自动停
      timer1 = setInterval(async () => {
        await loadVectorStats()
        const s = typeof isInProgress.value === 'object' ? isInProgress.value : isInProgress
        const pending = s?.pending ?? 0
        const processing = s?.processing ?? 0
        if (pending === 0 && processing === 0) {
          stop()
        }
      }, 3000)
      timer2 = setTimeout(stop, 60000)
    } else {
      // knowledge：单次 setTimeout，3s 后执行；执行时再判断是否继续调度
      timer1 = setTimeout(async () => {
        if (typeof loadList === 'function') {
          await loadList()
        } else {
          await loadVectorStats()
        }
        // 刷新后再次判断是否需要继续
        if (readIsInProgress()) {
          start()
        }
      }, 3000)
    }
  }

  /** 统一提取 isInProgress 当前布尔值 */
  const readIsInProgress = () => {
    const v = isInProgress?.value
    if (typeof v === 'boolean') return v
    if (typeof v === 'object' && v !== null) {
      return (v.pending ?? 0) > 0 || (v.processing ?? 0) > 0
    }
    return !!v
  }

  const stop = () => {
    if (timer1) { clearInterval(timer1); timer1 = null }
    if (timer2) { clearTimeout(timer2); timer2 = null }
  }

  onBeforeUnmount(stop)

  return { start, stop }
}
