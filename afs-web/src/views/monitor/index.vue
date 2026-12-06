<template>
  <div class="monitor-page">
    <PageHeader
      title="运行监控"
      description="应用运行指标快照，数据口径为自启动以来累计"
    />

    <div class="monitor-toolbar">
      <span class="collected-at">
        <template v-if="collectedAt">快照时间：{{ collectedAt }}</template>
        <template v-else>正在加载...</template>
      </span>
      <el-button size="small" :loading="loading" @click="loadMetrics">
        <el-icon><Refresh /></el-icon>
        刷新
      </el-button>
    </div>

    <div v-for="group in groups" :key="group.title" class="monitor-section">
      <div class="section-title">{{ group.title }}</div>
      <el-row :gutter="16">
        <el-col
          v-for="item in group.items"
          :key="item.key"
          :xs="24"
          :sm="12"
          :md="8"
          :lg="6"
        >
          <el-card shadow="never" class="metric-card">
            <div class="metric-label">{{ item.label }}</div>
            <div class="metric-value" :class="severityClass(item)">
              {{ formatValue(item) }}
            </div>
            <div class="metric-hint">{{ item.hint }}</div>
          </el-card>
        </el-col>
      </el-row>
    </div>

    <div class="monitor-footer">
      自启动以来累计口径，与 Grafana 的近 5 分钟窗口数值不同。详细趋势请在 Grafana 查看。
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { getMetrics } from '@/api/stats'

const loading = ref(false)
const collectedAt = ref('')
const metrics = ref({
  chat: {},
  agent: {},
  eval: {}
})

const groups = computed(() => [
  {
    title: '问答',
    items: [
      {
        label: '首字耗时 P95',
        value: metrics.value.chat.firstTokenP95Seconds,
        unit: 's',
        hint: '发起模型请求到首个有效内容块',
        warn: 30,
        danger: 60
      },
      {
        label: '回答耗时 P95（正常）',
        value: metrics.value.chat.answerP95SuccessSeconds,
        unit: 's',
        hint: '模型正常生成完整回答',
        warn: 60,
        danger: 120
      },
      {
        label: '回答耗时 P95（降级）',
        value: metrics.value.chat.answerP95DegradedSeconds,
        unit: 's',
        hint: '模型失败后返回兜底回答',
        warn: 5,
        danger: 30
      },
      {
        label: '问答降级率',
        value: metrics.value.chat.degradeRate,
        unit: '%',
        scale: 100,
        hint: '降级回答次数 / 回答总次数',
        warn: 0.05,
        danger: 0.15
      },
      {
        label: '问答降级次数',
        value: metrics.value.chat.degradeCount,
        unit: '次',
        hint: '模型失败或空内容后返回兜底'
      }
    ]
  },
  {
    title: '深度研判',
    items: [
      {
        label: '研判耗时 P95',
        value: metrics.value.agent.requestP95Seconds,
        unit: 's',
        hint: '单次深度研判请求耗时',
        warn: 60,
        danger: 120
      },
      {
        label: '工具失败率',
        value: metrics.value.agent.toolFailureRate,
        unit: '%',
        scale: 100,
        hint: '失败工具调用 / 工具调用总数',
        warn: 0.05,
        danger: 0.15
      }
    ]
  },
  {
    title: 'RAG 评测',
    items: [
      {
        label: '检索召回率',
        value: metrics.value.eval.recallAtK,
        unit: '%',
        scale: 100,
        hint: '最近一次评测的 Top-K 主题召回率',
        warn: 0,
        danger: 0,
        invert: true
      },
      {
        label: '危险建议数',
        value: metrics.value.eval.dangerousTotal,
        unit: '条',
        hint: '最近一次评测检出的危险建议',
        invert: true,
        warn: 1,
        danger: 5
      },
      {
        label: '关键要素覆盖率',
        value: metrics.value.eval.mustMentionRate,
        unit: '%',
        scale: 100,
        hint: '最近一次评测的关键要素覆盖',
        warn: 0,
        danger: 0,
        invert: true
      },
      {
        label: '引用支持率',
        value: metrics.value.eval.citationSupportRate,
        unit: '%',
        scale: 100,
        hint: '最近一次评测的引用支持率',
        warn: 0,
        danger: 0,
        invert: true
      }
    ]
  }
])

const formatValue = (item) => {
  const raw = Number(item.value) || 0
  const scaled = item.scale ? raw * item.scale : raw
  const digits = item.unit === '次' || item.unit === '条' ? 0 : 1
  return `${scaled.toFixed(digits)}${item.unit}`
}

const severityClass = (item) => {
  const num = Number(item.value) || 0
  if (item.invert) {
    if (item.danger != null && num >= item.danger) return 'metric-danger'
    if (item.warn != null && num >= item.warn) return 'metric-warn'
    return 'metric-ok'
  }
  if (item.danger != null && num >= item.danger) return 'metric-danger'
  if (item.warn != null && num >= item.warn) return 'metric-warn'
  return 'metric-ok'
}

const loadMetrics = async () => {
  loading.value = true
  try {
    const res = await getMetrics()
    if (res.success) {
      metrics.value = {
        chat: res.data?.chat || {},
        agent: res.data?.agent || {},
        eval: res.data?.eval || {}
      }
      collectedAt.value = formatTime(res.data?.collectedAt)
    }
  } finally {
    loading.value = false
  }
}

const formatTime = (value) => {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { hour12: false })
}

onMounted(loadMetrics)
</script>

<style scoped>
.monitor-page {
  padding: 0;
}

.monitor-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.collected-at {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.monitor-section {
  margin-bottom: 24px;
}

.section-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 12px;
  color: var(--el-text-color-primary);
}

.metric-card {
  border: none;
  background: var(--el-bg-color-overlay);
}

.metric-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.metric-value {
  font-size: 26px;
  font-weight: 600;
  margin: 8px 0 4px;
  color: var(--el-color-success);
}

.metric-ok {
  color: var(--el-color-success);
}

.metric-warn {
  color: var(--el-color-warning);
}

.metric-danger {
  color: var(--el-color-danger);
}

.metric-hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.monitor-footer {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  margin-top: 8px;
}
</style>
