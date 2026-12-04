<template>
  <div class="chat-page">
    <div class="chat-container">
      <div v-if="isMobile && sessionDrawerOpen" class="chat-mask" @click="closeSessionDrawer"></div>
      <div class="chat-sidebar-wrap" :class="{ 'mobile-open': sessionDrawerOpen }">
        <SessionList
          :sessions="sessions"
          :current-session-id="sessionId"
          @select="handleSelectSession"
          @delete="deleteSession"
          @new-chat="handleNewChat"
          @rename="renameSessionHandler"
        />
      </div>

      <div class="chat-main">
        <div v-if="isMobile" class="chat-mobile-bar">
          <el-button link class="mobile-btn" @click="sessionDrawerOpen = true">
            <el-icon :size="18"><Expand /></el-icon>
          </el-button>
          <span class="mobile-title">{{ currentSessionTitle }}</span>
          <el-button link class="mobile-btn" @click="handleNewChat">
            <el-icon :size="18"><Plus /></el-icon>
          </el-button>
        </div>
        <div class="chat-mode-bar">
          <div class="mode-inner">
            <el-radio-group v-model="mode" size="small" @change="handleModeChange">
              <el-radio-button value="chat">快速问答</el-radio-button>
              <el-radio-button value="agent">深度研判</el-radio-button>
            </el-radio-group>
            <p v-if="mode === 'agent'" class="mode-hint">粘贴可疑短信、聊天记录或转账描述，进行多步研判</p>
          </div>
        </div>
        <div
          ref="messagesContainer"
          class="chat-messages"
          :class="{ 'is-empty': !historyLoading && messages.length === 0 }"
        >
          <ContentSkeleton
            v-if="historyLoading && messages.length === 0"
            class="chat-skeleton"
            variant="list"
            :count="3"
          />
          <QuickQuestions
            v-else-if="messages.length === 0"
            :groups="mode === 'agent' ? agentQuestionGroups : questionGroups"
            :mode="mode"
            @select="sendQuickQuestion"
          />

          <MessageBubble
            v-for="(msg, index) in messages"
            :key="index"
            :msg="msg"
            :loading="loading && index === messages.length - 1"
            :can-regenerate="!loading && msg.role === 'assistant' && index === messages.length - 1"
            @toggle-sources="toggleSources(index)"
            @open-source="openSource"
            @regenerate="regenerate(index)"
          />
        </div>

        <ChatInput v-model="inputMessage" :loading="loading" :mode="mode" @send="sendMessage" @stop="stopGeneration" />
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Phone, Lock, Expand, Plus } from '@element-plus/icons-vue'
import { getChatSessions, getSessionMessages, deleteSession as deleteSessionApi, renameSession as renameSessionApi } from '@/api/chat'
import { handleAuthExpired } from '@/utils/request'
import SessionList from '@/components/business/SessionList.vue'
import MessageBubble from '@/components/business/MessageBubble.vue'
import ChatInput from '@/components/business/ChatInput.vue'
import QuickQuestions from '@/components/business/QuickQuestions.vue'
import ContentSkeleton from '@/components/common/ContentSkeleton.vue'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const sessionId = ref(null)
const sessions = ref([])
const messages = ref([])
const inputMessage = ref('')
const loading = ref(false)
// 历史消息加载中：用于首屏骨架屏，避免切换会话时闪空
const historyLoading = ref(false)
const messagesContainer = ref(null)
// chat=快速 RAG 问答，agent=深度研判；两种会话在数据库按 mode 隔离
const mode = ref('chat')
// 移动端：会话列表改为抽屉，避免固定 240px 侧栏挤压主区域
const isMobile = ref(false)
const sessionDrawerOpen = ref(false)
let chatMediaQuery = null
let abortController = null
// 每次 sendMessage 自增的请求 ID，用于 finally 守卫：防止被中断的旧流
// 回来把新流的 loading 状态错误复位（模块级 abortController 引用比较太脆弱，
// 在 async/await 时序下容易因为边界场景意外失配）
let currentRequestId = 0

const questionGroups = [
  {
    label: '识别诈骗',
    icon: Search,
    questions: ['什么是电信诈骗？', '如何识别网络诈骗？', '刷单返利是真的吗？']
  },
  {
    label: '应对措施',
    icon: Phone,
    questions: ['遇到诈骗怎么办？', '有哪些常见诈骗手法？']
  },
  {
    label: '日常防护',
    icon: Lock,
    questions: ['如何保护个人信息？']
  }
]

const agentQuestionGroups = [
  {
    label: '可疑短信',
    icon: Search,
    questions: [
      '您的账户涉嫌洗钱，请将资金转入安全账户，否则将被冻结',
      '点击链接领取退款，需先缴纳保证金'
    ]
  },
  {
    label: '转账要求',
    icon: Lock,
    questions: [
      '对方让我共享屏幕并转账到安全账户',
      '导师带我投资，承诺稳赚不赔，让我先垫付'
    ]
  }
]

const loadSessions = async () => {
  if (!userStore.isLoggedIn) return
  try {
    const res = await getChatSessions(mode.value)
    if (res.success) {
      sessions.value = res.data || []
    }
  } catch (e) {
    // 静默失败：会话列表异常不影响主问答流程
  }
}

const loadHistory = async (id) => {
  historyLoading.value = true
  try {
    const res = await getSessionMessages(id)
    if (!res.success) return
    messages.value = (res.data || []).map(m => {
      // 单条 sources JSON 解析容错：一条脏数据不拖垮整段历史
      let sources = []
      if (m.sources) {
        if (typeof m.sources === 'string') {
          try {
            sources = JSON.parse(m.sources)
          } catch {
            sources = []
          }
        } else {
          sources = m.sources
        }
      }
      return {
        ...m,
        sources,
        // 历史消息没有来源记录时，按"未引用知识库"展示
        noEvidence: m.role === 'assistant' && !m.sources,
        degraded: m.degraded === true,
        showSources: false,
        // 历史消息不落库工具过程，只恢复最终回答
        steps: [],
        risk: null,
        agentMode: mode.value === 'agent'
      }
    })
    scrollToBottom()
  } catch (e) {
    // 静默失败：历史消息加载异常时保持当前内容
  } finally {
    historyLoading.value = false
  }
}

const selectSession = (id) => {
  if (loading.value) {
    interruptGeneration()
    loadSessions().catch(() => {})
  }
  sessionId.value = id
  loadHistory(id)
}

const newChat = () => {
  if (loading.value) {
    interruptGeneration()
    loadSessions().catch(() => {})
  }
  sessionId.value = null
  messages.value = []
  inputMessage.value = ''
}

// 切换模式时开启一段新的会话，避免快速问答和深度研判的历史互相污染
const handleModeChange = () => {
  if (loading.value) interruptGeneration()
  sessionId.value = null
  messages.value = []
  inputMessage.value = ''
  loadSessions().catch(() => {})
}

const closeSessionDrawer = () => {
  sessionDrawerOpen.value = false
}

// 移动端选择/新建后自动收起抽屉
const handleSelectSession = (id) => {
  selectSession(id)
  closeSessionDrawer()
}

const handleNewChat = () => {
  newChat()
  closeSessionDrawer()
}

const syncMobile = (event) => {
  isMobile.value = event.matches
  if (!event.matches) sessionDrawerOpen.value = false
}

const currentSessionTitle = computed(
  () => sessions.value.find(s => s.id === sessionId.value)?.title || (mode.value === 'agent' ? '深度研判' : '智能问答')
)

const deleteSession = async (id) => {
  try {
    await ElMessageBox.confirm('确定要删除该对话吗？', '提示', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning'
    })
    await deleteSessionApi(id)
    sessions.value = sessions.value.filter(s => s.id !== id)
    if (sessionId.value === id) {
      newChat()
    }
    ElMessage.success('删除成功')
  } catch (e) {
    if (e !== 'cancel') {
      // 拦截器已统一提示错误
    }
  }
}

const renameSessionHandler = async ({ id, title }) => {
  try {
    await renameSessionApi(id, title)
    const session = sessions.value.find(s => s.id === id)
    if (session) session.title = title
    ElMessage.success('重命名成功')
  } catch (e) {
    // 拦截器已统一提示错误
  }
}

const toggleSources = (index) => {
  messages.value[index].showSources = !messages.value[index].showSources
}

const scrollToBottom = () => {
  nextTick(() => {
    if (messagesContainer.value) {
      messagesContainer.value.scrollTop = messagesContainer.value.scrollHeight
    }
  })
}

const sendMessage = async (content) => {
  if (!content || loading.value) return
  if (!userStore.isLoggedIn) {
    ElMessage.warning('请先登录')
    return
  }

  // 自增请求 ID，finally 用它判断自己是不是当前活动的请求
  const myRequestId = ++currentRequestId
  loading.value = true

  try {
    const params = {
      content: content,
      sessionId: sessionId.value
    }

    messages.value.push({ role: 'user', content: content, createTime: new Date() })
    scrollToBottom()

    const assistantMessage = {
      role: 'assistant',
      content: '',
      sources: [],
      noEvidence: false,
      degraded: false,
      stopped: false,
      showSources: false,
      // 深度研判的工具调用过程与风险徽章
      steps: [],
      risk: null,
      agentMode: mode.value === 'agent'
    }
    const assistantIndex = messages.value.length
    messages.value.push(assistantMessage)

    const controller = new AbortController()
    abortController = controller
    const endpoint = mode.value === 'agent' ? '/api/chat/agent/stream' : '/api/chat/send'
    const response = await fetch(endpoint, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${userStore.token}`
      },
      body: JSON.stringify(params),
      signal: controller.signal
    })

    if (response.status === 401) {
      // 尝试读取后端返回的提示消息（SSE 流的 body 可能有 JSON message 字段）
      let serverMessage = ''
      try {
        const text = await response.clone().text()
        const parsed = JSON.parse(text)
        serverMessage = parsed.message || ''
      } catch {
        // body 不是 JSON 或读取失败，留给 handleAuthExpired 用默认值
      }
      handleAuthExpired(serverMessage)
      return
    }
    if (!response.ok) {
      throw new Error('请求失败')
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let sessionIdReceived = null
    let buffer = ''

    const handleLine = (line) => {
      // 兼容 "data: {...}"（手写）与 "data:{...}"（Spring SSE 输出，无空格）两种格式
      if (!line.startsWith('data:')) return
      const data = line.substring(5).trimStart()
      if (data === '[DONE]') return
      try {
        const json = JSON.parse(data)
        if (json.sessionId) {
          sessionIdReceived = json.sessionId
        }
        if (json.sources) {
          messages.value[assistantIndex].sources = json.sources
        }
        // 后端完成来源门控后下发：无可引用来源时前端展示"未引用知识库"提示
        if (json.noEvidence !== undefined) {
          messages.value[assistantIndex].noEvidence = json.noEvidence
        }
        // 降级回复：本条不是模型生成。若仍有达标来源，后端会紧随其后下发 sources，
        // 前端据此展示"知识库原文摘录"，因此此处不清空来源
        if (json.degraded) {
          messages.value[assistantIndex].degraded = true
        }
        // 深度研判过程事件：工具开始/结束与风险等级
        if (json.type === 'tool_start') {
          const target = messages.value[assistantIndex]
          target.steps = [...(target.steps || []), {
            name: json.tool,
            args: json.args,
            status: 'running',
            summary: ''
          }]
        }
        if (json.type === 'tool_result') {
          const target = messages.value[assistantIndex]
          const step = [...(target.steps || [])].reverse()
            .find(s => s.name === json.tool && s.status === 'running')
          if (step) {
            step.status = 'done'
            step.summary = json.summary
            step.ok = json.ok
          }
        }
        if (json.type === 'risk') {
          messages.value[assistantIndex].risk = {
            level: json.level,
            score: json.score,
            signals: json.signals || []
          }
        }
        if (json.content) {
          messages.value[assistantIndex].content += json.content
          const container = messagesContainer.value
          if (container) {
            const isAtBottom = container.scrollTop + container.clientHeight >= container.scrollHeight - 20
            if (isAtBottom) {
              scrollToBottom()
            }
          }
        }
      } catch (e) {
        console.error('解析流式数据失败:', e)
      }
    }

    while (true) {
      const { done, value } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      // 最后一段可能被网络分片截断，留到下一个分片拼接
      buffer = lines.pop()

      for (const line of lines) {
        handleLine(line)
      }
    }

    if (buffer) {
      handleLine(buffer)
    }

    if (sessionIdReceived) {
      sessionId.value = sessionIdReceived
      await loadSessions()
    }
  } catch (e) {
    if (e.name !== 'AbortError') {
      ElMessage.error('发送失败')
      const last = messages.value[messages.value.length - 1]
      if (last && last.role === 'assistant' && !last.content) {
        last.content = '回答失败，请稍后重试。'
      }
    }
  } finally {
    // 只有当前请求仍是最新的那个，才复位 loading：
    // 如果中间用户点了新对话/切换会话（interruptGeneration 会 abort 旧流），
    // 或紧接着发了新问题（currentRequestId 被自增到 myRequestId+1），
    // 这里必须跳过复位，避免覆盖新流的 loading=true 状态
    if (myRequestId === currentRequestId) {
      loading.value = false
      abortController = null
    }
  }
}

// 中止在途生成流并复位 loading，用于切换会话/点新对话时立即响应
const interruptGeneration = () => {
  abortController?.abort()
  abortController = null
  loading.value = false
}

const stopGeneration = () => {
  const last = messages.value[messages.value.length - 1]
  if (last && last.role === 'assistant') {
    if (last.content) {
      last.stopped = true
    } else {
      last.content = '已停止生成。'
    }
  }
  abortController?.abort()
}

const sendQuickQuestion = (question) => {
  sendMessage(question)
}

// 重新生成：定位该回答对应的用户问题，截断其后的消息后重新发送
const regenerate = (index) => {
  if (loading.value) return
  if (!userStore.isLoggedIn) {
    ElMessage.warning('请先登录')
    return
  }
  let userIndex = -1
  for (let i = index - 1; i >= 0; i--) {
    if (messages.value[i].role === 'user') {
      userIndex = i
      break
    }
  }
  if (userIndex === -1) return
  const content = messages.value[userIndex].content
  messages.value.splice(userIndex)
  sendMessage(content)
}

// 来源卡片 → 详情：知识库展开并定位，案例直接打开详情弹窗
const openSource = (src) => {
  const id = Number(src.id)
  if (!id) return
  const path = src.type === 'knowledge' ? '/knowledge' : '/cases'
  router.push({ path, query: { id } })
}

onMounted(() => {
  chatMediaQuery = window.matchMedia('(max-width: 767px)')
  isMobile.value = chatMediaQuery.matches
  chatMediaQuery.addEventListener?.('change', syncMobile)

  if (route.params.sessionId) {
    sessionId.value = parseInt(route.params.sessionId)
    loadHistory(sessionId.value)
  }
  loadSessions()

  // 首页快捷问题带参进入：自动发送，并清除 query 防止刷新重复发送
  const presetQuestion = route.query.q
  if (presetQuestion && typeof presetQuestion === 'string') {
    sendMessage(presetQuestion)
    router.replace({ path: '/chat' })
  }
})

onUnmounted(() => {
  chatMediaQuery?.removeEventListener?.('change', syncMobile)
})
</script>

<style scoped>
.chat-page {
  height: 100vh;
}

.chat-container {
  display: flex;
  height: 100%;
  background: white;
  overflow: hidden;
}

.chat-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.chat-mode-bar {
  display: flex;
  justify-content: center;
  padding: 12px 24px 0;
  background: var(--brand-bg-card);
}

.mode-inner {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  width: 100%;
  max-width: 640px;
}

.mode-hint {
  margin: 0;
  text-align: center;
  font-size: 12px;
  color: var(--brand-text-sub);
}

/* 空状态：整块垂直居中，避免头重脚轻 */
.chat-messages.is-empty {
  display: flex;
  align-items: center;
  justify-content: center;
}

.chat-skeleton {
  width: 100%;
}

.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px;
  background-color: var(--brand-bg-card);
}

/* 消息列居中限宽（子组件根元素会继承本作用域属性） */
.chat-messages > * {
  max-width: 800px;
  margin-left: auto;
  margin-right: auto;
}

.chat-sidebar-wrap {
  display: flex;
  flex-shrink: 0;
}

.chat-mobile-bar {
  display: none;
}

@media (max-width: 767px) {
  .chat-sidebar-wrap {
    position: fixed;
    top: 0;
    left: 0;
    height: 100vh;
    z-index: 1600;
    transform: translateX(-100%);
    transition: transform 0.28s ease;
  }

  .chat-sidebar-wrap.mobile-open {
    transform: translateX(0);
    box-shadow: 2px 0 12px rgba(0, 0, 0, 0.28);
  }

  .chat-mask {
    position: fixed;
    inset: 0;
    z-index: 1500;
    background: rgba(0, 0, 0, 0.45);
  }

  .chat-mobile-bar {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 8px 12px;
    border-bottom: 1px solid var(--brand-border-color-lighter);
    background: var(--brand-bg-card);
  }

  .chat-mobile-bar .mobile-btn {
    color: var(--brand-text-regular);
  }

  .chat-mobile-bar .mobile-title {
    flex: 1;
    min-width: 0;
    text-align: center;
    font-size: 14px;
    color: var(--brand-text-main);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .chat-messages {
    padding: 16px;
  }

  .chat-mode-bar {
    padding: 10px 16px 0;
  }

  .mode-hint {
    display: none;
  }

  .chat-input {
    padding: 10px 12px 14px;
  }
}
</style>
