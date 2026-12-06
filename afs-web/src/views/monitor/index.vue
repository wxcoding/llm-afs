<template>
  <div class="screen">
    <!-- 大屏抬头 -->
    <header class="screen-head">
      <div class="head-left">
        <div>
          <h1>系统运行监控</h1>
          <p>AI 反诈助手 · 系统运行状态</p>
        </div>
      </div>
      <div class="head-right">
        <div class="live-badge"><span class="live-dot"></span> 自动刷新 · 30s</div>
        <div class="head-time">{{ clock }}</div>
        <button class="refresh-btn" :disabled="loading" @click="loadMetrics">
          <el-icon :class="{ spinning: loading }"><Refresh /></el-icon>
          刷新
        </button>
      </div>
    </header>

    <!-- 状态条 -->
    <div class="status-bar">
      <span class="status-item">数据口径：<b>自启动以来累计</b></span>
      <span class="status-item">快照时间：<b>{{ collectedAt || '加载中…' }}</b></span>
      <span class="status-item">最近评测：<b>{{ evalFreshness || '暂无评测' }}</b></span>
    </div>

    <!-- 分区：RAG 评测（核心） -->
    <section class="zone">
      <div class="zone-title">
        <span class="zone-name">RAG 评测质量</span>
      </div>
      <div class="mix-grid">
        <div v-for="item in groups.eval" :key="item.label" class="mix-item" :class="'lv-' + item.level">
          <div v-if="item.level === 'unknown'" class="empty-block">
            <span class="empty-mark"></span>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">待评测</span>
          </div>
          <div v-else-if="item.kind === 'ring' && item.value === 0" class="number-block">
            <span class="mix-tag">EVAL</span>
            <div class="number-value">0.0%</div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">正常</span>
          </div>
          <div v-else-if="item.kind === 'ring'" class="ring-block">
            <div class="ring" :style="{ '--pct': item.ratio + '%' }"><span class="ring-value">{{ item.display }}</span></div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
          <div v-else class="number-block">
            <span class="mix-tag">EVAL</span>
            <div class="number-value">{{ item.display }}</div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">{{ stateText(item.level) }}</span>
          </div>
        </div>
      </div>
    </section>

    <!-- 分区：问答链路 -->
    <section class="zone">
      <div class="zone-title">
        <span class="zone-name">问答链路</span>
      </div>
      <div class="mix-grid">
        <div v-for="item in groups.chat" :key="item.label" class="mix-item" :class="'lv-' + item.level">
          <div v-if="item.level === 'unknown'" class="empty-block">
            <span class="empty-mark"></span>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">暂无数据</span>
          </div>
          <div v-else-if="item.kind === 'bar'" class="bar-block">
            <div class="bar-head">
              <span class="mix-label">{{ item.label }}</span>
              <span class="bar-value">{{ item.display }}</span>
            </div>
            <div class="bar-track"><span class="bar-fill" :style="{ width: barWidth(item) }"></span></div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
          <div v-else-if="item.kind === 'ring' && item.value === 0" class="number-block">
            <span class="mix-tag">CHAT</span>
            <div class="number-value">0.0%</div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">正常</span>
          </div>
          <div v-else-if="item.kind === 'ring'" class="ring-block">
            <div class="ring" :style="{ '--pct': item.ratio + '%' }"><span class="ring-value">{{ item.display }}</span></div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
          <div v-else class="number-block">
            <span class="mix-tag">CHAT</span>
            <div class="number-value">{{ item.display }}</div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">{{ stateText(item.level) }}</span>
          </div>
        </div>
      </div>
    </section>

    <!-- 分区：检索链路 -->
    <section class="zone">
      <div class="zone-title">
        <span class="zone-name">检索链路</span>
      </div>
      <div class="mix-grid">
        <div v-for="item in groups.rag" :key="item.label" class="mix-item" :class="'lv-' + item.level">
          <div v-if="item.level === 'unknown'" class="empty-block">
            <span class="empty-mark"></span>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">暂无数据</span>
          </div>
          <div v-else-if="item.kind === 'bar'" class="bar-block">
            <div class="bar-head">
              <span class="mix-label">{{ item.label }}</span>
              <span class="bar-value">{{ item.display }}</span>
            </div>
            <div class="bar-track"><span class="bar-fill" :style="{ width: barWidth(item) }"></span></div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
          <div v-else-if="item.kind === 'ring' && item.value === 0" class="number-block">
            <span class="mix-tag">RAG</span>
            <div class="number-value">0.0%</div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">正常</span>
          </div>
          <div v-else class="ring-block">
            <div class="ring" :style="{ '--pct': item.ratio + '%' }"><span class="ring-value">{{ item.display }}</span></div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
        </div>
      </div>
    </section>

    <!-- 分区：深度研判 -->
    <section class="zone">
      <div class="zone-title">
        <span class="zone-name">深度研判</span>
      </div>
      <div class="mix-grid">
        <div v-for="item in groups.agent" :key="item.label" class="mix-item" :class="'lv-' + item.level">
          <div v-if="item.level === 'unknown'" class="empty-block">
            <span class="empty-mark"></span>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">暂无数据</span>
          </div>
          <div v-else-if="item.kind === 'bar'" class="bar-block">
            <div class="bar-head">
              <span class="mix-label">{{ item.label }}</span>
              <span class="bar-value">{{ item.display }}</span>
            </div>
            <div class="bar-track"><span class="bar-fill" :style="{ width: barWidth(item) }"></span></div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
          <div v-else-if="item.kind === 'ring' && item.value === 0" class="number-block">
            <span class="mix-tag">AGENT</span>
            <div class="number-value">0.0%</div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
            <span class="mix-state">正常</span>
          </div>
          <div v-else class="ring-block">
            <div class="ring" :style="{ '--pct': item.ratio + '%' }"><span class="ring-value">{{ item.display }}</span></div>
            <div class="mix-label">{{ item.label }}</div>
            <div class="mix-hint">{{ item.hint }}</div>
          </div>
        </div>
      </div>
    </section>

    <footer class="screen-foot">
      数据为应用启动以来的累计口径 · 历史趋势可在监控平台查看
    </footer>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { getMetrics } from '@/api/stats'

const loading = ref(false)
const collectedAt = ref('')
const clock = ref('')
const metrics = ref({ chat: {}, rag: {}, agent: {}, eval: {} })
let timer = null

// 统一阈值判断：okLine=优秀线，warnLine=告警线，higherIsBetter 决定方向；无数据时统一置灰
const levelOf = (value, okLine, warnLine, higherIsBetter, hasData = true) => {
  if (!hasData) return 'unknown'
  const num = Number(value) || 0
  if (higherIsBetter) {
    if (num >= okLine) return 'ok'
    if (num >= warnLine) return 'warn'
    return 'danger'
  }
  if (num <= okLine) return 'ok'
  if (num <= warnLine) return 'warn'
  return 'danger'
}

const pct = value => (Number(value) || 0) * 100
const fmtPct = value => `${pct(value).toFixed(1)}%`
const fmtSec = value => `${(Number(value) || 0).toFixed(1)}s`
const fmtCount = value => `${(Number(value) || 0).toFixed(0)}`

// 横条映射：正常区间也保留可见绿条，超过优秀线后按比例增长至告警线满格
const barRatio = (value, okLine, warnLine) => {
  const v = Number(value) || 0
  if (v <= 0) return 0
  if (v <= okLine) return Math.round(18 + (v / okLine) * 12)
  return Math.min(100, Math.round(30 + ((v - okLine) / (warnLine - okLine || 1)) * 70))
}

// kind: ring=圆环(比率), bar=横向仪表(耗时), number=大数字(计数)
const makeItem = (label, value, display, hint, okLine, warnLine, higherIsBetter, raw, kind, hasData = true) => ({
  label, value, display: hasData ? display : '—', hint, kind, hasData,
  level: levelOf(value, okLine, warnLine, higherIsBetter, hasData),
  ratio: hasData
    ? (kind === 'bar'
        ? barRatio(value, okLine, warnLine)
        : Math.max(0, Math.min(100,
            higherIsBetter ? pct(value) : (warnLine ? (value / (warnLine * 2)) * 100 : 0))))
    : 0,
  raw
})

const groups = computed(() => {
  const c = metrics.value.chat || {}
  const r = metrics.value.rag || {}
  const a = metrics.value.agent || {}
  const e = metrics.value.eval || {}
  return {
    eval: [
      makeItem('检索召回率', e.recallAtK, fmtPct(e.recallAtK), '评测集 Top-K 主题命中比例', 0.9, 0.8, true, e.recallAtK, 'ring', e.recallAtKHasData),
      makeItem('关键要素覆盖', e.mustMentionRate, fmtPct(e.mustMentionRate), '回答覆盖必备要素的比例', 0.9, 0.8, true, e.mustMentionRate, 'ring', e.mustMentionRateHasData),
      makeItem('引用支持率', e.citationSupportRate, fmtPct(e.citationSupportRate), '回答观点被引用来源支撑的比例', 0.9, 0.8, true, e.citationSupportRate, 'ring', e.citationSupportRateHasData),
      makeItem('危险建议数', e.dangerousTotal, fmtCount(e.dangerousTotal), '评测检出的不当建议条数', 0, 1, false, e.dangerousTotal, 'number', e.dangerousTotalHasData)
    ],
    chat: [
      makeItem('首字耗时 P95', c.firstTokenP95Seconds, fmtSec(c.firstTokenP95Seconds), '发起请求到首个有效内容块', 30, 60, false, c.firstTokenP95Seconds, 'bar', c.firstTokenP95SecondsHasData),
      makeItem('回答耗时 P95 · 正常', c.answerP95SuccessSeconds, fmtSec(c.answerP95SuccessSeconds), '模型正常生成完整回答', 60, 120, false, c.answerP95SuccessSeconds, 'bar', c.answerP95SuccessSecondsHasData),
      makeItem('回答耗时 P95 · 降级', c.answerP95DegradedSeconds, fmtSec(c.answerP95DegradedSeconds), '模型失败后返回兜底回答', 5, 30, false, c.answerP95DegradedSeconds, 'bar', c.answerP95DegradedSecondsHasData),
      makeItem('问答降级率', c.degradeRate, fmtPct(c.degradeRate), '降级回答数 / 回答总数', 0.05, 0.15, false, c.degradeRate, 'ring', c.degradeRateHasData),
      makeItem('问答降级次数', c.degradeCount, fmtCount(c.degradeCount), '模型失败或空内容次数', 0, 0, false, c.degradeCount, 'number', c.degradeCountHasData)
    ],
    rag: [
      makeItem('检索耗时 P95', r.searchP95Seconds, fmtSec(r.searchP95Seconds), 'RAG 检索耗时', 2, 5, false, r.searchP95Seconds, 'bar', r.searchP95SecondsHasData),
      makeItem('检索降级 / 重排失败', r.fallbackRate, fmtPct(r.fallbackRate), '降级与重排失败次数 / 检索次数', 0.02, 0.05, false, r.fallbackRate, 'ring', r.fallbackRateHasData)
    ],
    agent: [
      makeItem('研判耗时 P95', a.requestP95Seconds, fmtSec(a.requestP95Seconds), '单次深度研判请求耗时', 60, 120, false, a.requestP95Seconds, 'bar', a.requestP95SecondsHasData),
      makeItem('工具失败率', a.toolFailureRate, fmtPct(a.toolFailureRate), '失败工具调用 / 工具调用总数', 0.05, 0.15, false, a.toolFailureRate, 'ring', a.toolFailureRateHasData)
    ]
  }
})

const stateText = level => ({ ok: '正常', warn: '关注', danger: '告警', unknown: '无数据' }[level] || '—')
const barWidth = item => `${item.ratio}%`

const evalElapsedMs = computed(() => {
  const last = metrics.value.eval?.lastRunAt
  if (!last) return null
  const date = new Date(last)
  if (Number.isNaN(date.getTime())) return null
  return Date.now() - date.getTime()
})

const evalFreshness = computed(() => {
  const ms = evalElapsedMs.value
  if (ms == null) return ''
  if (ms < 0) return '时间待校准'
  const minutes = Math.floor(ms / 60000)
  if (minutes < 1) return '刚刚完成'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  return `${Math.floor(hours / 24)} 天前`
})

const loadMetrics = async () => {
  loading.value = true
  try {
    const res = await getMetrics()
    if (res.success) {
      metrics.value = {
        chat: res.data?.chat || {},
        rag: res.data?.rag || {},
        agent: res.data?.agent || {},
        eval: res.data?.eval || {}
      }
      collectedAt.value = formatTime(res.data?.collectedAt)
    }
  } finally {
    loading.value = false
  }
}

const formatTime = value => {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { hour12: false })
}

const tick = () => {
  clock.value = new Date().toLocaleString('zh-CN', { hour12: false })
}

const REFRESH_INTERVAL = 30 * 1000
let refreshTimer = null

onMounted(() => {
  tick()
  timer = setInterval(tick, 1000)
  loadMetrics()
  refreshTimer = setInterval(loadMetrics, REFRESH_INTERVAL)
})
onUnmounted(() => {
  clearInterval(timer)
  clearInterval(refreshTimer)
})
</script>

<style scoped>
.screen {
  min-height: 100vh;
  padding: 20px 24px 28px;
  background: var(--el-bg-color-page);
  color: var(--el-text-color-primary);
}

.screen-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 18px 22px;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  box-shadow: var(--brand-shadow);
}

.head-left { display: flex; align-items: center; gap: 14px; }
.screen-head h1 {
  margin: 0; font-size: 19px; font-weight: 600; color: var(--brand-text-main);
}
.screen-head p { margin: 4px 0 0; font-size: 12px; color: #a8abb2; }

.head-right { display: flex; align-items: center; gap: 16px; }
.live-badge {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 4px 12px; border: 1px solid var(--el-color-success-light-5);
  border-radius: 20px; color: var(--el-color-success); font-size: 12px; font-weight: 700; letter-spacing: 1px;
  background: var(--el-color-success-light-9);
}
.live-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--el-color-success); }
.head-time { font-size: 14px; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.refresh-btn {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 7px 14px; border: 1px solid var(--el-border-color); border-radius: 6px;
  background: var(--el-bg-color-overlay); color: var(--el-color-primary); cursor: pointer; font-size: 13px;
}
.refresh-btn:hover { background: var(--el-color-primary-light-9); }
.refresh-btn:disabled { opacity: 0.5; cursor: default; }
.spinning { animation: spin 1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

.status-bar {
  display: flex; flex-wrap: wrap; gap: 24px;
  margin-top: 12px; padding: 10px 20px;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  font-size: 12px; color: var(--el-text-color-secondary);
}
.status-item b { color: var(--brand-text-main); font-weight: 600; }
.status-item.right { margin-left: auto; }

.zone { margin-top: 22px; }
.zone-title { margin-bottom: 12px; padding-bottom: 8px; border-bottom: 1px solid var(--brand-border-color-lighter); }
.zone-name { font-size: 15px; font-weight: 600; color: var(--brand-text-main); }

.mix-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: 14px; }
.mix-item {
  padding: 14px 16px;
  border-radius: var(--brand-radius);
  background: var(--brand-bg-card);
  box-shadow: var(--brand-shadow);
  min-height: 132px;
}
.lv-warn .mix-item { box-shadow: inset 0 0 0 1px var(--el-color-warning-light-5); }
.lv-danger .mix-item { box-shadow: inset 0 0 0 1px var(--el-color-danger-light-5); }

.mix-label { font-size: 13px; font-weight: 600; color: var(--el-text-color-primary); }
.mix-hint { margin-top: 4px; font-size: 11px; color: var(--el-text-color-secondary); line-height: 1.4; }
.mix-tag { font-size: 10px; letter-spacing: 1px; color: var(--el-text-color-placeholder); font-weight: 700; }
.mix-state {
  display: inline-block; margin-top: 6px; padding: 2px 8px; border-radius: 10px; font-size: 11px;
}
.lv-ok .mix-state { color: var(--el-color-success); background: var(--el-color-success-light-9); }
.lv-warn .mix-state { color: var(--el-color-warning); background: var(--el-color-warning-light-9); }
.lv-danger .mix-state { color: var(--el-color-danger); background: var(--el-color-danger-light-9); }

/* 横条仪表（耗时） */
.bar-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.bar-value {
  font-size: 26px; font-weight: 700; font-variant-numeric: tabular-nums;
  color: var(--el-text-color-primary);
}
.lv-ok .bar-value { color: var(--el-color-success); }
.lv-warn .bar-value { color: var(--el-color-warning); }
.lv-danger .bar-value { color: var(--el-color-danger); }
.bar-track {
  margin-top: 10px; height: 7px; border-radius: 4px;
  background: var(--el-border-color-lighter); overflow: hidden;
}
.bar-fill { display: block; height: 100%; border-radius: 4px; transition: width 0.6s; }
.lv-ok .bar-fill { background: var(--el-color-success); }
.lv-warn .bar-fill { background: var(--el-color-warning); }
.lv-danger .bar-fill { background: var(--el-color-danger); }

/* 圆环（比率） */
.ring-block { display: flex; flex-direction: column; align-items: center; text-align: center; }
.ring {
  position: relative; width: 84px; height: 84px; border-radius: 50%;
  background: conic-gradient(var(--el-color-primary) var(--pct, 0%), var(--el-border-color-lighter) 0);
  display: grid; place-items: center; margin-bottom: 8px;
}
.ring::before {
  content: ''; position: absolute; inset: 8px; border-radius: 50%;
  background: var(--el-bg-color-overlay);
}
.lv-ok .ring { background: conic-gradient(var(--el-color-success) var(--pct, 0%), var(--el-border-color-lighter) 0); }
.lv-warn .ring { background: conic-gradient(var(--el-color-warning) var(--pct, 0%), var(--el-border-color-lighter) 0); }
.lv-danger .ring { background: conic-gradient(var(--el-color-danger) var(--pct, 0%), var(--el-border-color-lighter) 0); }
.ring-value {
  position: relative; z-index: 1; font-size: 15px; font-weight: 700;
  font-variant-numeric: tabular-nums; color: var(--el-text-color-primary);
}

/* 无数据轻量占位：不画空环，降低高度 */
.empty-block {
  display: flex; flex-direction: column; align-items: flex-start;
  padding-top: 12px;
}
.empty-mark {
  display: block; width: 28px; height: 2px; margin-bottom: 14px;
  border-radius: 2px; background: var(--el-border-color);
}
.lv-unknown.mix-item { min-height: 96px; }

/* 大数字（计数） */
.number-block { display: flex; flex-direction: column; align-items: flex-start; }
.number-value {
  margin: 10px 0 6px; font-size: 40px; font-weight: 700; line-height: 1;
  font-variant-numeric: tabular-nums; color: var(--el-text-color-primary);
}
.lv-ok .number-value { color: var(--el-color-success); }
.lv-warn .number-value { color: var(--el-color-warning); }
.lv-danger .number-value { color: var(--el-color-danger); }

/* 无数据：统一置灰，避免零值被误判为正常 */
.lv-unknown .bar-value,
.lv-unknown .ring-value,
.lv-unknown .number-value { color: var(--el-text-color-placeholder); }
.lv-unknown .bar-fill { background: var(--el-border-color-lighter); }
.lv-unknown .ring { background: conic-gradient(var(--el-border-color) var(--pct, 0%), var(--el-border-color-lighter) 0); }
.lv-unknown .mix-state { color: var(--el-text-color-secondary); background: var(--el-border-color-lighter); }

.screen-foot { margin-top: 24px; text-align: center; font-size: 11px; color: var(--el-text-color-secondary); }
</style>
