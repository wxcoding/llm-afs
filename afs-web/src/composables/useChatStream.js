import { ref, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { handleAuthExpired } from '@/utils/request'
import { parseSseLine, SseLineReader } from '@/utils/sse'

/**
 * SSE 流式聊天发送与解析：抽离自 chat/index.vue 的 sendMessage L294-463。
 *
 * 页面需要向 composable 注入：
 *   - config.getEndpoint()        endpoint URL（chat vs agent 不同）
 *   - config.getToken()            userStore.token
 *   - config.getIsLoggedIn()       userStore.isLoggedIn
 *   - config.getSessionId()       当前 sessionId ref 的值
 *   - config.handlers.onUserMessage(content)
 *       页面添加 user 消息 + 创建 assistant 占位消息；返回 assistant 在 messages 数组中的 index
 *   - config.handlers.onEvent(json, assistantIndex)
 *       处理每个 SSE JSON 事件：sources/content/degraded/steps/risk/noEvidence
 *       assistantIndex 由 onUserMessage 返回
 *   - config.handlers.onSessionIdReceived(sessionId)
 *       流结束后收到的新会话 ID（首轮对话时后端下发）
 *   - config.handlers.onError(error)
 *       非中止错误时，页面可追加"回答失败"占位
 *
 * composable 返回：
 *   - loading          ref：发送中/等待首字
 *   - sendMessage(content): Promise<void>
 *   - stopGeneration()  中止在途生成（按钮点击）
 *   - interruptGeneration() 立即中止 + 复位 loading（切换会话/新对话）
 */
export function useChatStream(config) {
  const loading = ref(false)
  let abortController = null
  let currentRequestId = 0

  const getEndpoint = typeof config.getEndpoint === 'function'
    ? config.getEndpoint
    : () => config.getEndpoint
  const handlers = config.handlers || {}

  const sendMessage = async (content) => {
    if (!content || loading.value) return
    if (!config.getIsLoggedIn?.()) {
      ElMessage.warning('请先登录')
      return
    }

    const myRequestId = ++currentRequestId
    loading.value = true

    try {
      const assistantIndex = typeof handlers.onUserMessage === 'function'
        ? handlers.onUserMessage(content)
        : -1

      const endpoint = getEndpoint()
      const response = await fetch(endpoint, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${config.getToken()}`
        },
        body: JSON.stringify({
          content,
          sessionId: config.getSessionId?.() ?? null
        }),
        signal: (abortController = new AbortController()).signal
      })

      if (response.status === 401) {
        let serverMessage = ''
        try {
          const text = await response.clone().text()
          serverMessage = JSON.parse(text)?.message || ''
        } catch {
          // body 不是 JSON，留给 handleAuthExpired 用默认值
        }
        handleAuthExpired(serverMessage)
        return
      }
      if (!response.ok) {
        throw new Error('请求失败')
      }

      const streamReader = response.body.getReader()
      const decoder = new TextDecoder()
      const lineReader = new SseLineReader()
      let sessionIdReceived = null

      const handleLine = (line) => {
        const result = parseSseLine(line)
        if (!result || result.type === 'done') return
        const json = result.payload

        if (json.sessionId) sessionIdReceived = json.sessionId

        if (typeof handlers.onEvent === 'function') {
          handlers.onEvent(json, assistantIndex)
        }
      }

      while (true) {
        const { done, value } = await streamReader.read()
        if (done) break

        const chunk = decoder.decode(value, { stream: true })
        for (const line of lineReader.feed(chunk)) {
          handleLine(line)
        }
      }

      // 流结束后可能残留最后一段（无 \n 结尾）
      const tail = lineReader.flush()
      if (tail) handleLine(tail)

      if (sessionIdReceived) {
        handlers.onSessionIdReceived?.(sessionIdReceived)
      }
    } catch (e) {
      if (e.name !== 'AbortError') {
        ElMessage.error('发送失败')
        handlers.onError?.(e)
      }
    } finally {
      // 只有当前请求仍是最新的那个，才复位 loading：
      // 中间用户点新对话/切换会话会 abort 旧流，或发了新问题让 currentRequestId 自增
      if (myRequestId === currentRequestId) {
        loading.value = false
        abortController = null
      }
    }
  }

  const stopGeneration = () => {
    abortController?.abort()
  }

  // 中止 + 立即复位 loading，用于切换会话/点新对话时立即响应
  const interruptGeneration = () => {
    abortController?.abort()
    abortController = null
    loading.value = false
  }

  onBeforeUnmount(() => {
    interruptGeneration()
  })

  return { loading, sendMessage, stopGeneration, interruptGeneration }
}
