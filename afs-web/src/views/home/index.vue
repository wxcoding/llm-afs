<template>
  <div class="home">
    <!-- 主入口：直接提问 -->
    <section class="hero">
      <ShieldIcon :size="240" class="hero-watermark" />
      <div class="hero-inner">
        <div class="hero-eyebrow">
          <span class="eyebrow-dot"></span>
          AI 反诈助手
          <template v-if="loaded">· 知识库 {{ stats.knowledgeCount || 0 }} 篇</template>
        </div>
        <h1 class="hero-title">{{ greeting }}，今天想了解哪类诈骗？</h1>
        <p class="hero-sub">
          描述你遇到的情况，或直接粘贴可疑话术，系统会结合案例库与知识库给出判断依据和应对建议。
        </p>

        <div class="ask-box">
          <el-icon class="ask-icon"><Search /></el-icon>
          <input
            v-model="question"
            class="ask-input"
            type="text"
            placeholder="例如：自称公检法要求转账到「安全账户」，是诈骗吗？"
            @keyup.enter="submit"
          />
          <button class="ask-btn" :disabled="!question.trim()" @click="submit">
            <el-icon><Promotion /></el-icon>
            <span>开始咨询</span>
          </button>
        </div>

        <div class="hot-questions">
          <span class="hot-label">常用</span>
          <button v-for="q in hotQuestions" :key="q" class="hot-chip" @click="gotoChat(q)">
            {{ q }}
          </button>
        </div>
      </div>
    </section>

    <!-- 指标条 -->
    <section class="metric-strip">
      <div v-for="item in metrics" :key="item.label" class="metric">
        <div class="metric-value">{{ loaded ? item.value : '–' }}</div>
        <div class="metric-label">{{ item.label }}</div>
      </div>
    </section>

    <div class="workspace">
      <div class="col-main">
        <!-- RAG 指标概览 -->
        <section v-if="isAdmin" class="panel rag-panel">
          <header class="panel-head">
            <div>
              <h2>RAG 效果概览</h2>
              <p>问答与检索质量、评测结果一览</p>
            </div>
            <el-button type="primary" plain size="small" @click="router.push('/monitor')">
              查看完整指标
              <el-icon><ArrowRight /></el-icon>
            </el-button>
          </header>

          <div class="rag-gauges">
            <div v-for="item in gaugeItems" :key="item.label" class="gauge-item">
              <div class="gauge-head">
                <span class="gauge-label">{{ item.label }}</span>
                <span class="gauge-value" :class="item.level">{{ item.value }}</span>
              </div>
              <div class="gauge-track">
                <span class="gauge-fill" :class="item.level" :style="{ width: item.ratio * 100 + '%' }"></span>
                <span class="gauge-mark" :style="{ left: item.warnRatio * 100 + '%' }"></span>
              </div>
              <div class="gauge-hint">{{ item.hint }}</div>
            </div>
          </div>

          <div class="rag-rings">
            <div v-for="item in ringItems" :key="item.label" class="ring-item">
              <div class="ring" :class="item.level" :style="{ '--pct': item.ratio * 100 + '%' }">
                <span class="ring-value">{{ item.value }}</span>
              </div>
              <div class="ring-label">{{ item.label }}</div>
              <div class="ring-hint">{{ item.hint }}</div>
            </div>
          </div>

          <div class="rag-foot">
            <span class="rag-source">
              <el-icon><CircleCheck /></el-icon>
              系统自动采集 · 口径为自启动以来累计
            </span>
            <span v-if="evalFreshness" class="rag-freshness" :class="{ stale: evalStale }">
              <el-icon><Clock /></el-icon>
              {{ evalFreshness }}{{ evalStale ? ' · 数据较旧' : '' }}
            </span>
            <span v-if="metricsCollectedAt" class="rag-time">快照 {{ metricsCollectedAt }}</span>
          </div>

          <button class="rag-entry" @click="router.push('/monitor')">
            <span>查看问答、检索、深度研判等完整运行指标</span>
            <el-icon><ArrowRight /></el-icon>
          </button>
        </section>

        <!-- 案例类型分布 -->
        <section class="panel">
          <header class="panel-head">
            <div>
              <h2>案例类型分布</h2>
              <p>按当前案例库统计，共 {{ totalCases }} 条</p>
            </div>
            <el-button link type="primary" @click="$router.push('/cases')">
              查看全部
              <el-icon><ArrowRight /></el-icon>
            </el-button>
          </header>

          <div v-if="typeRows.length" class="bars">
            <div v-for="row in typeRows" :key="row.name" class="bar-row">
              <span class="bar-name">{{ row.name }}</span>
              <div class="bar-track">
                <div
                  class="bar-fill"
                  :style="{ width: row.percent + '%', background: row.color }"
                ></div>
              </div>
              <span class="bar-value">{{ row.count }}</span>
            </div>
          </div>
          <p v-else class="empty-hint">暂无案例数据，新增案例后这里会自动统计各类骗术的分布。</p>
        </section>

        <!-- 最近案例 -->
        <section class="panel">
          <header class="panel-head">
            <div>
              <h2>最近案例</h2>
              <p>最新收录的诈骗手法与被骗过程</p>
            </div>
            <el-button link type="primary" @click="$router.push('/cases')">
              进入案例库
              <el-icon><ArrowRight /></el-icon>
            </el-button>
          </header>

          <ul v-if="recentCases.length" class="case-list">
            <li
              v-for="c in recentCases"
              :key="c.id"
              class="case-item"
              @click="$router.push('/cases')"
            >
              <span
                class="case-type"
                :style="{ color: typeColor(c.type), background: typeColor(c.type) + '1A' }"
              >{{ c.type || '未分类' }}</span>
              <div class="case-body">
                <h3 class="case-title">{{ c.title }}</h3>
                <p class="case-desc">{{ plainText(c.content) }}</p>
              </div>
              <el-icon class="case-arrow"><ArrowRight /></el-icon>
            </li>
          </ul>
          <p v-else class="empty-hint">还没有案例，去案例库录入第一条吧。</p>
        </section>
      </div>

      <aside class="col-side">
        <!-- 知识库更新 -->
        <section class="panel">
          <header class="panel-head">
            <div>
              <h2>知识库更新</h2>
              <p>最近维护的防骗知识</p>
            </div>
          </header>

          <ul v-if="recentKnowledge.length" class="know-list">
            <li
              v-for="k in recentKnowledge"
              :key="k.id"
              class="know-item"
              @click="$router.push('/knowledge')"
            >
              <span class="know-dot"></span>
              <div class="know-body">
                <h3 class="know-title">{{ k.title }}</h3>
                <p class="know-meta">{{ k.category || '未分类' }}</p>
              </div>
            </li>
          </ul>
          <p v-else class="empty-hint">知识库还没有内容。</p>

          <el-button class="know-more" @click="$router.push('/knowledge')">
            <el-icon><Reading /></el-icon>
            查看完整知识库
          </el-button>
        </section>
      </aside>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Search, Promotion, ArrowRight, Reading, CircleCheck, Clock } from '@element-plus/icons-vue'
import ShieldIcon from '@/components/common/ShieldIcon.vue'
import { useUserStore } from '@/stores/user'
import { getPublicStats, getMetrics } from '@/api/stats'
import { getAllCases } from '@/api/cases'
import { getAllKnowledge } from '@/api/knowledge'
import { getScamTypeColor } from '@/utils/scamTypes'

const hotQuestions = [
  '遇到诈骗怎么办？',
  '银行卡被盗刷怎么办？',
  '如何保护个人信息？',
  '如何识别网络诈骗？'
]

const router = useRouter()
const userStore = useUserStore()

const isAdmin = computed(() => userStore.isAdmin)

const question = ref('')
const loaded = ref(false)
const stats = ref({ knowledgeCount: 0, caseCount: 0, messageCount: 0, sessionCount: 0 })
const caseList = ref([])
const knowledgeList = ref([])
const runMetrics = ref({ chat: {}, rag: {}, eval: {} })
const metricsCollectedAt = ref('')

const greeting = computed(() => {
  const hour = new Date().getHours()
  const word = hour < 6 ? '夜深了' : hour < 12 ? '早上好' : hour < 18 ? '下午好' : '晚上好'
  const name = userStore.user?.nickname || userStore.user?.username
  return name ? `${word}，${name}` : word
})

const metrics = computed(() => [
  { label: '知识库文章', value: stats.value.knowledgeCount || 0 },
  { label: '诈骗案例', value: stats.value.caseCount || 0 },
  { label: '问答消息', value: stats.value.messageCount || 0 },
  { label: '会话数', value: stats.value.sessionCount || 0 }
])

const totalCases = computed(() => caseList.value.length)

// RAG 效果概览：首字/回答/检索耗时、问答降级率、评测召回率、检索降级与重排失败
// okLine=优秀线，warnLine=告警线；higherIsBetter 决定方向；无数据时统一置灰显示「—」
const ragLevel = (value, okLine, warnLine, higherIsBetter = false, hasData = true) => {
  if (!hasData) return 'unknown'
  const num = Number(value) || 0
  if (higherIsBetter) {
    if (num >= okLine) return 'ok'
    if (num >= warnLine) return 'warn'
    return 'danger'
  }
  if (num > warnLine) return 'danger'
  if (num > okLine) return 'warn'
  return 'ok'
}

const percent = value => `${((Number(value) || 0) * 100).toFixed(1)}%`
const seconds = value => `${(Number(value) || 0).toFixed(1)}s`

// 耗时类：大数字 + 横向仪表条，填充比例按告警线归一化
const gaugeItem = (label, value, hasData, warnLine, dangerLine, hint) => ({
  label,
  value: hasData ? seconds(value) : '—',
  hint,
  level: ragLevel(value, warnLine, dangerLine, false, hasData),
  ratio: hasData ? Math.min(1, (Number(value) || 0) / dangerLine) : 0,
  warnRatio: Math.min(1, warnLine / dangerLine)
})

// 比率类：圆环，越高越好的指标直接用原值填充，越低越好的按告警线归一化
const ringItem = (label, value, hasData, display, hint, okLine, warnLine, higherIsBetter = false) => ({
  label,
  value: hasData ? display : '—',
  hint,
  level: ragLevel(value, okLine, warnLine, higherIsBetter, hasData),
  ratio: hasData ? Math.min(1, higherIsBetter ? (Number(value) || 0) : (Number(value) || 0) / (warnLine || 1)) : 0
})

const ragItems = computed(() => {
  const chat = runMetrics.value.chat || {}
  const rag = runMetrics.value.rag || {}
  const e = runMetrics.value.eval || {}
  return [
    gaugeItem('首字耗时', chat.firstTokenP95Seconds, chat.firstTokenP95SecondsHasData, 30, 60, '发起请求到首个有效内容块 P95'),
    gaugeItem('回答耗时', chat.answerP95SuccessSeconds, chat.answerP95SuccessSecondsHasData, 60, 120, '模型整条回答生成 P95'),
    gaugeItem('检索耗时', rag.searchP95Seconds, rag.searchP95SecondsHasData, 2, 5, 'RAG 检索 P95'),
    ringItem('问答降级率', chat.degradeRate, chat.degradeRateHasData, percent(chat.degradeRate), '模型失败转兜底回答的比例', 0.05, 0.15),
    ringItem('检索降级 / 重排失败', rag.fallbackRate, rag.fallbackRateHasData, percent(rag.fallbackRate), '降级与重排失败次数 / 检索次数', 0.02, 0.05),
    ringItem('评测召回率', e.recallAtK, e.recallAtKHasData, percent(e.recallAtK), '评测集 Top-K 主题命中比例', 0.9, 0.8, true)
  ]
})

const gaugeItems = computed(() => ragItems.value.filter(item => item.warnRatio != null))
const ringItems = computed(() => ragItems.value.filter(item => item.warnRatio == null))

const typeColor = getScamTypeColor

const typeRows = computed(() => {
  const total = caseList.value.length
  if (!total) return []
  const counts = new Map()
  caseList.value.forEach(c => {
    const type = c.type || '未分类'
    counts.set(type, (counts.get(type) || 0) + 1)
  })
  return [...counts.entries()]
    .map(([name, count]) => ({
      name,
      count,
      color: typeColor(name),
      percent: Math.round((count / total) * 100)
    }))
    .sort((a, b) => b.count - a.count)
})

const byCreateTimeDesc = (a, b) => new Date(b.createTime || 0) - new Date(a.createTime || 0)

const recentCases = computed(() => [...caseList.value].sort(byCreateTimeDesc).slice(0, 3))
const recentKnowledge = computed(() => [...knowledgeList.value].sort(byCreateTimeDesc).slice(0, 5))

// 列表摘要：去掉换行与多余空白，避免撑破单行
const plainText = text => (text || '').replace(/\s+/g, ' ').trim()

const submit = () => {
  const q = question.value.trim()
  if (!q) return
  gotoChat(q)
}

const gotoChat = q => {
  router.push({ path: '/chat', query: { q } })
}

const loadData = async () => {
  const [statsRes, casesRes, knowledgeRes] = await Promise.allSettled([
    getPublicStats(),
    getAllCases(),
    getAllKnowledge()
  ])
  if (statsRes.status === 'fulfilled' && statsRes.value?.success) {
    stats.value = { ...stats.value, ...(statsRes.value.data || {}) }
  }
  if (casesRes.status === 'fulfilled' && casesRes.value?.success) {
    caseList.value = casesRes.value.data || []
  }
  if (knowledgeRes.status === 'fulfilled' && knowledgeRes.value?.success) {
    knowledgeList.value = knowledgeRes.value.data || []
  }
  if (isAdmin.value) {
    try {
      const metricsRes = await getMetrics()
      if (metricsRes.success) {
        runMetrics.value = {
          chat: metricsRes.data?.chat || {},
          rag: metricsRes.data?.rag || {},
          eval: metricsRes.data?.eval || {}
        }
        metricsCollectedAt.value = formatTime(metricsRes.data?.collectedAt)
      }
    } catch (e) {
      // 运行指标加载失败不影响首页其他内容
    }
  }
  loaded.value = true
}

const formatTime = value => {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleTimeString('zh-CN', { hour12: false })
}

const evalElapsedMs = computed(() => {
  const last = runMetrics.value.eval?.lastRunAt
  if (!last) return null
  const date = new Date(last)
  if (Number.isNaN(date.getTime())) return null
  return Date.now() - date.getTime()
})

const evalFreshness = computed(() => {
  const ms = evalElapsedMs.value
  if (ms == null) return ''
  if (ms < 0) return '评测时间待校准'
  const minutes = Math.floor(ms / 60000)
  if (minutes < 1) return '刚刚完成评测'
  if (minutes < 60) return `评测于 ${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `评测于 ${hours} 小时前`
  return `评测于 ${Math.floor(hours / 24)} 天前`
})

const evalStale = computed(() => evalElapsedMs.value != null && evalElapsedMs.value > 24 * 60 * 60 * 1000)

onMounted(loadData)
</script>

<style scoped>
.home {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding-bottom: 8px;
}

/* ========== 主入口 ========== */
.hero {
  position: relative;
  overflow: hidden;
  background: var(--brand-sidebar-bg);
  border-radius: var(--brand-radius-lg);
  padding: 36px 40px 32px;
}

.hero-watermark {
  position: absolute;
  top: -56px;
  right: -32px;
  color: #ffffff;
  opacity: 0.05;
  pointer-events: none;
}

.hero-inner {
  position: relative;
  z-index: 1;
  max-width: 860px;
}

.hero-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  letter-spacing: 0.4px;
  color: rgba(255, 255, 255, 0.66);
}

.eyebrow-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #67c23a;
  box-shadow: 0 0 0 3px rgba(103, 194, 58, 0.18);
}

.hero-title {
  margin: 14px 0 8px;
  font-size: 26px;
  line-height: 1.35;
  font-weight: 600;
  letter-spacing: 0.2px;
  color: #ffffff;
}

.hero-sub {
  margin: 0 0 22px;
  max-width: 640px;
  font-size: 13.5px;
  line-height: 1.7;
  color: rgba(255, 255, 255, 0.6);
}

.ask-box {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 6px 6px 16px;
  background: #ffffff;
  border-radius: 10px;
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.18);
}

.ask-icon {
  font-size: 18px;
  color: #a8abb2;
  flex-shrink: 0;
}

.ask-input {
  flex: 1;
  min-width: 0;
  height: 44px;
  border: none;
  outline: none;
  background: transparent;
  color: #303133;
  font-size: 14px;
  font-family: inherit;
}

.ask-input::placeholder {
  color: #b6b9be;
}

.ask-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 44px;
  padding: 0 20px;
  border: none;
  border-radius: 8px;
  background: var(--el-color-primary);
  color: #ffffff;
  font-size: 14px;
  font-family: inherit;
  cursor: pointer;
  flex-shrink: 0;
  transition: background 0.2s ease;
}

.ask-btn:hover:not(:disabled) {
  background: var(--el-color-primary-dark-2);
}

.ask-btn:disabled {
  background: #c6e2ff;
  cursor: not-allowed;
}

.hot-questions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}

.hot-label {
  font-size: 12px;
  color: rgba(255, 255, 255, 0.45);
}

.hot-chip {
  padding: 6px 12px;
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  color: rgba(255, 255, 255, 0.82);
  font-size: 12.5px;
  font-family: inherit;
  cursor: pointer;
  transition: all 0.2s ease;
}

.hot-chip:hover {
  border-color: rgba(255, 255, 255, 0.28);
  background: rgba(255, 255, 255, 0.16);
  color: #ffffff;
}

/* ========== 指标条 ========== */
.metric-strip {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: 18px 0;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  box-shadow: var(--brand-shadow);
}

.metric {
  position: relative;
  padding: 0 24px;
}

.metric + .metric::before {
  content: '';
  position: absolute;
  left: 0;
  top: 6px;
  bottom: 6px;
  width: 1px;
  background: var(--brand-border-color-lighter);
}

.metric-value {
  font-size: 28px;
  font-weight: 600;
  line-height: 1.1;
  color: var(--brand-text-main);
  font-variant-numeric: tabular-nums;
}

.metric-label {
  margin-top: 6px;
  font-size: 12px;
  color: var(--brand-text-sub);
}

/* ========== 工作区 ========== */
.workspace {
  display: grid;
  grid-template-columns: minmax(0, 1.9fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.col-main,
.col-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.panel {
  padding: 18px 20px 20px;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  box-shadow: var(--brand-shadow);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 18px;
}

.panel-head h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--brand-text-main);
}

.panel-head p {
  margin: 4px 0 0;
  font-size: 12px;
  color: #a8abb2;
}

.empty-hint {
  margin: 0;
  padding: 6px 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: #a8abb2;
}

/* 类型分布 */
.bars {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.bar-row {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr) 36px;
  align-items: center;
  gap: 12px;
}

.bar-name {
  font-size: 13px;
  color: var(--brand-text-regular);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bar-track {
  height: 8px;
  border-radius: 999px;
  background: #f2f4f7;
  overflow: hidden;
}

.bar-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 0.5s ease;
}

.bar-value {
  font-size: 13px;
  text-align: right;
  color: var(--brand-text-main);
  font-variant-numeric: tabular-nums;
}

/* 最近案例 */
.case-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.case-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 14px 0;
  border-top: 1px solid #f5f7fa;
  cursor: pointer;
}

.case-item:first-child {
  padding-top: 0;
  border-top: none;
}

.case-item:last-child {
  padding-bottom: 0;
}

.case-type {
  flex-shrink: 0;
  margin-top: 1px;
  padding: 2px 8px;
  border-radius: 4px;
  font-size: 11.5px;
  line-height: 18px;
  white-space: nowrap;
}

.case-body {
  flex: 1;
  min-width: 0;
}

.case-title {
  margin: 0;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--brand-text-main);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: color 0.2s ease;
}

.case-item:hover .case-title {
  color: var(--el-color-primary);
}

.case-desc {
  margin: 5px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--brand-text-sub);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.case-arrow {
  margin-top: 3px;
  font-size: 13px;
  color: #c0c4cc;
}

/* 知识库更新 */
.know-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.know-item {
  display: flex;
  gap: 10px;
  padding: 11px 0;
  border-top: 1px solid #f5f7fa;
  cursor: pointer;
}

.know-item:first-child {
  padding-top: 0;
  border-top: none;
}

.know-dot {
  flex-shrink: 0;
  width: 6px;
  height: 6px;
  margin-top: 7px;
  border-radius: 50%;
  background: var(--el-color-primary-light-3);
}

.know-body {
  min-width: 0;
}

.know-title {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--brand-text-main);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  transition: color 0.2s ease;
}

.know-item:hover .know-title {
  color: var(--el-color-primary);
}

.know-meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--brand-text-sub);
}

.know-more {
  width: 100%;
  margin-top: 16px;
}

/* ========== RAG 效果概览（沿用首页 panel 柔和风格） ========== */
.rag-panel {
  /* 背景/边框/圆角/阴影均沿用 .panel，仅保留内部布局 */
}

/* 耗时：大数字 + 横向仪表条 */
.rag-gauges {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
  margin-bottom: 18px;
}

.gauge-item {
  padding: 2px 4px;
}

.gauge-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.gauge-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-text-main);
}

.gauge-value {
  font-size: 26px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.gauge-value.ok { color: var(--el-color-success); }
.gauge-value.warn { color: var(--el-color-warning); }
.gauge-value.danger { color: var(--el-color-danger); }
.gauge-value.unknown { color: var(--el-text-color-placeholder); }

.gauge-track {
  position: relative;
  height: 7px;
  margin-top: 8px;
  border-radius: 4px;
  background: var(--el-border-color-lighter);
  overflow: visible;
}

.gauge-fill {
  display: block;
  height: 100%;
  border-radius: 4px;
  transition: width 0.6s;
}

.gauge-fill.ok { background: var(--el-color-success); }
.gauge-fill.warn { background: var(--el-color-warning); }
.gauge-fill.danger { background: var(--el-color-danger); }
.gauge-fill.unknown { background: var(--el-border-color-lighter); }

.gauge-mark {
  position: absolute;
  top: -3px;
  width: 2px;
  height: 13px;
  background: var(--el-text-color-secondary);
  border-radius: 1px;
}

.gauge-hint {
  margin-top: 6px;
  font-size: 11px;
  color: var(--brand-text-sub);
  line-height: 1.4;
}

/* 比率：圆环 */
.rag-rings {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
  padding-top: 14px;
  border-top: 1px solid var(--el-border-color-lighter);
}

.ring-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.ring {
  position: relative;
  width: 82px;
  height: 82px;
  border-radius: 50%;
  background: conic-gradient(var(--ring-color, var(--el-color-primary)) var(--pct, 0%), var(--el-border-color-lighter) 0);
  display: grid;
  place-items: center;
}

.ring::before {
  content: '';
  position: absolute;
  inset: 8px;
  border-radius: 50%;
  background: var(--el-bg-color-overlay);
}

.ring.ok { --ring-color: var(--el-color-success); }
.ring.warn { --ring-color: var(--el-color-warning); }
.ring.danger { --ring-color: var(--el-color-danger); }
.ring.unknown { --ring-color: var(--el-border-color); }

.ring-value {
  position: relative;
  z-index: 1;
  font-size: 15px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--el-text-color-primary);
}

.ring-label {
  margin-top: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-text-main);
}

.ring-hint {
  margin-top: 4px;
  font-size: 11px;
  color: var(--brand-text-sub);
  line-height: 1.4;
}

.rag-foot {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 16px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
  font-size: 11px;
  color: var(--brand-text-sub);
}

.rag-source {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--el-color-success);
}

.rag-freshness {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--el-color-success);
}
.rag-freshness.stale { color: var(--el-color-warning); }

.rag-time {
  margin-left: auto;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

/* 柔和的详情入口，与面板风格一致 */
.rag-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  margin-top: 12px;
  padding: 9px 14px;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 8px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-size: 12.5px;
  font-family: inherit;
  cursor: pointer;
  transition: background 0.2s ease, border-color 0.2s ease;
}
.rag-entry:hover {
  background: var(--el-color-primary-light-8);
  border-color: var(--el-color-primary-light-3);
}

/* ========== 响应式 ========== */
@media (max-width: 1100px) {
  .workspace {
    grid-template-columns: minmax(0, 1fr);
  }

  .rag-gauges,
  .rag-rings {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .metric-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    row-gap: 18px;
  }

  .metric:nth-child(3)::before {
    display: none;
  }
}

@media (max-width: 720px) {
  .hero {
    padding: 24px 20px;
  }

  .hero-title {
    font-size: 20px;
  }

  .ask-box {
    flex-wrap: wrap;
  }

  .ask-input {
    height: 38px;
  }

  .ask-btn {
    width: 100%;
    justify-content: center;
  }

  .rag-gauges,
  .rag-rings {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .gauge-value {
    font-size: 22px;
  }

  .rag-foot {
    flex-direction: column;
    align-items: flex-start;
  }

  .metric-strip {
    grid-template-columns: minmax(0, 1fr);
    row-gap: 16px;
  }

  .metric::before {
    display: none;
  }
}
</style>
