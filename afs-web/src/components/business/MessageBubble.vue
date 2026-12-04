<template>
  <div :class="['message', msg.role]">
    <div class="message-avatar">
      <ShieldIcon v-if="msg.role !== 'user'" :size="22" />
      <el-avatar v-else :size="36" :src="userAvatar" class="user-avatar">{{ userInitial }}</el-avatar>
    </div>
    <div class="message-body">
      <div v-if="msg.agentMode && msg.steps && msg.steps.length" class="agent-timeline">
        <div v-for="(step, si) in msg.steps" :key="si" class="agent-step">
          <span class="agent-step-dot" :class="{ done: step.status === 'done', failed: step.ok === false }"></span>
          <span class="agent-step-name">{{ toolLabel(step.name) }}</span>
          <span class="agent-step-summary">{{ step.summary || '执行中...' }}</span>
        </div>
      </div>
      <div v-if="msg.risk" class="risk-badge" :class="'risk-' + String(msg.risk.level).toLowerCase()">
        风险等级：{{ riskText(msg.risk.level) }}（{{ msg.risk.score }} 分）
        <span v-if="msg.risk.signals && msg.risk.signals.length"> · 命中 {{ msg.risk.signals.length }} 项可疑话术</span>
      </div>
      <div v-if="loading && !msg.content" class="message-loading">
        <span class="loading-dots">{{ msg.agentMode ? '正在进行多步研判...' : '正在检索知识库并生成回答...' }}</span>
      </div>
      <div v-if="msg.content" class="message-content" :class="{ streaming: loading }">
        <div class="markdown-body" @click="handleContentClick" v-html="renderedContent"></div>
      </div>
      <div v-if="msg.role === 'user' && formattedTime" class="message-time">{{ formattedTime }}</div>
      <div
        v-if="msg.role === 'assistant' && msg.content && !loading"
        class="message-actions"
      >
        <el-button link size="small" class="action-btn" @click="copyAnswer">
          <el-icon :size="13"><DocumentCopy /></el-icon>
          <span>复制</span>
        </el-button>
        <el-button
          v-if="canRegenerate"
          link
          size="small"
          class="action-btn"
          @click="$emit('regenerate')"
        >
          <el-icon :size="13"><Refresh /></el-icon>
          <span>重新生成</span>
        </el-button>
      </div>
      <div v-if="!loading && msg.sources && msg.sources.length > 0" class="message-sources">
        <div class="sources-header" @click="$emit('toggle-sources')">
          <span class="sources-title">
            <el-icon :size="14"><Collection /></el-icon>
            参考来源 ({{ msg.sources.length }})
          </span>
          <el-icon :size="12" class="sources-arrow">
            <ArrowUp v-if="msg.showSources" />
            <ArrowDown v-else />
          </el-icon>
        </div>
        <div v-show="msg.showSources" class="sources-list">
          <div
            v-for="(src, si) in msg.sources"
            :key="si"
            class="source-card"
            :class="{ clickable: !!src.id }"
            @click="openSource(src)"
          >
            <div class="source-card-top">
              <span :class="['source-badge', src.type === 'knowledge' ? 'is-knowledge' : 'is-case']">
                {{ src.type === 'knowledge' ? '知识库' : '案例库' }}
              </span>
              <span v-if="src.category" class="source-category">{{ src.category }}</span>
              <span class="source-score">{{ scoreText(src.score) }}</span>
            </div>
            <div class="source-card-title">{{ src.title || '无标题' }}</div>
            <p v-if="src.content" class="source-card-snippet">{{ snippet(src.content) }}</p>
            <div class="score-track">
              <i class="score-fill" :style="{ width: scorePercent(src.score) }"></i>
            </div>
          </div>
        </div>
      </div>
      <div v-if="!loading && msg.stopped" class="message-stopped">已停止生成</div>
      <div v-if="!loading && msg.noEvidence" class="message-no-evidence">
        <el-icon :size="13"><WarningFilled /></el-icon>
        未检索到可信的知识库依据，回答仅供参考。涉及转账、验证码或疑似诈骗，请停止操作并拨打 96110 核实。
      </div>
      <div v-if="!loading && msg.degraded" class="message-degraded">
        <el-icon :size="13"><WarningFilled /></el-icon>
        {{ msg.sources && msg.sources.length > 0 ? '以上为知识库原文摘录，未经模型总结' : '回答服务暂时异常，请稍后重试' }}
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { ElMessage } from 'element-plus'
import {
  Collection,
  ArrowUp,
  ArrowDown,
  WarningFilled,
  DocumentCopy,
  Refresh
} from '@element-plus/icons-vue'
import MarkdownIt from 'markdown-it'
import ShieldIcon from '@/components/common/ShieldIcon.vue'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  msg: { type: Object, required: true },
  loading: { type: Boolean, default: false },
  canRegenerate: { type: Boolean, default: false }
})

const emit = defineEmits(['toggle-sources', 'open-source', 'regenerate'])

// 深度研判过程展示：工具名与风险等级
const TOOL_LABELS = {
  searchKnowledge: '检索防范知识',
  searchScamCase: '检索相似案例',
  assessRisk: '评估风险等级',
  getReportGuide: '生成报告结构'
}
const toolLabel = name => TOOL_LABELS[name] || name
const RISK_LABELS = { HIGH: '高危', MEDIUM: '中危', LOW: '低危' }
const riskText = level => RISK_LABELS[level] || level || '未知'

const userStore = useUserStore()
// 用户头像优先取个人资料，未设置或加载失败时回退到默认头像 / 昵称首字
const userAvatar = computed(() => userStore.user?.avatar || '/avatars/default.jpg')
const userInitial = computed(() => (userStore.displayName || 'U').slice(0, 1).toUpperCase())

// 关闭 html 保留原始 HTML 的解析，从源头规避 XSS；链接统一新窗口打开
const md = new MarkdownIt({ html: false, linkify: true, breaks: true })
const defaultLinkOpen = md.renderer.rules.link_open
md.renderer.rules.link_open = (tokens, idx, options, env, self) => {
  tokens[idx].attrSet('target', '_blank')
  tokens[idx].attrSet('rel', 'noopener noreferrer')
  return defaultLinkOpen
    ? defaultLinkOpen(tokens, idx, options, env, self)
    : self.renderToken(tokens, idx, options)
}

/**
 * 根据 blockquote 内部文本关键词自动着色：
 * - 警告类（含 ⚠️、警告、96110、立即、危险）→ 红色警告卡
 * - 提示类（含 💡、提示、建议、方法、技巧）→ 绿色提示卡
 * - 其他 → 默认蓝色提示卡
 */
const blockquoteClassify = (text) => {
  if (/⚠️|警告|96110|立即|危险|禁止|不要|切勿/.test(text)) return 'blockquote-warn'
  if (/💡|提示|建议|方法|技巧|如何/.test(text)) return 'blockquote-tip'
  return 'blockquote-info'
}

// 在 markdown-it core 阶段给 blockquote token 注入语义 class，
// 内部遍历 token 是 md parser 的本职工作，不属于 Vue computed 的副作用范畴。
md.core.ruler.after('inline', 'blockquote-classify', (state) => {
  const tokens = state.tokens
  for (let i = 0; i < tokens.length; i++) {
    if (tokens[i].type !== 'blockquote_open') continue
    let inner = ''
    let depth = 1
    let j = i + 1
    while (j < tokens.length && depth > 0) {
      const tj = tokens[j]
      if (tj.type === 'blockquote_open') depth++
      else if (tj.type === 'blockquote_close') depth--
      else if (tj.content) inner += tj.content
      j++
    }
    tokens[i].attrSet('class', blockquoteClassify(inner))
  }
})

// 正文引用角标：把回答里的 [1] 这类标记渲染成可点击上标，与右侧来源卡片联动。
// 仅当序号落在来源数量范围内才转换，避免普通方括号数字被误判；标签本身不参与匹配。
const injectCitationBadges = (html, max) => {
  if (!max) return html
  return html.replace(/(<[^>]*>)|\[(\d+)\]/g, (match, tag, num) => {
    if (tag) return tag
    const n = Number(num)
    if (n < 1 || n > max) return match
    return `<sup class="cite-badge" data-cite="${n}">${n}</sup>`
  })
}

const renderedContent = computed(() => {
  const html = md.render(props.msg.content || '')
  return injectCitationBadges(html, props.msg.sources?.length || 0)
})

// 点击正文角标：有来源 id 直接跳详情，否则展开来源列表
const handleContentClick = (event) => {
  const badge = event.target.closest?.('.cite-badge')
  if (!badge) return
  const index = Number(badge.dataset.cite) - 1
  const src = props.msg.sources?.[index]
  if (!src) return
  if (src.id) emit('open-source', src)
  else emit('toggle-sources')
}

// 复制回答原文（markdown 文本），优先使用剪贴板 API，降级到临时 textarea
const copyAnswer = async () => {
  const text = props.msg.content || ''
  if (!text) return
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    } else {
      const textarea = document.createElement('textarea')
      textarea.value = text
      textarea.style.position = 'fixed'
      textarea.style.opacity = '0'
      document.body.appendChild(textarea)
      textarea.select()
      document.execCommand('copy')
      document.body.removeChild(textarea)
    }
    ElMessage.success('已复制')
  } catch (e) {
    ElMessage.error('复制失败')
  }
}

// ---- 来源卡片 ----
const scoreValue = (score) => (typeof score === 'number' && score >= 0 ? Math.min(score, 1) : null)
const scoreText = (score) => {
  const value = scoreValue(score)
  // 负数/缺失表示后端无可用相似度（多为关键词命中），不伪造百分比
  return value === null ? '关键词命中' : `${(value * 100).toFixed(1)}%`
}
const scorePercent = (score) => {
  const value = scoreValue(score)
  return `${value === null ? 0 : Math.round(value * 100)}%`
}
const snippet = (text) => {
  const plain = String(text || '').replace(/\s+/g, ' ').trim()
  return plain.length > 90 ? `${plain.slice(0, 90)}…` : plain
}

// 点击来源卡片跳转到对应知识/案例详情；缺少 id 时不做跳转
const openSource = (src) => {
  if (!src?.id) return
  emit('open-source', src)
}

// 时间展示规则：今天只显示时分，昨天加"昨天"，更早显示月日；跨年再补年份
const pad = (n) => String(n).padStart(2, '0')
const isSameDay = (a, b) =>
  a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate()

const formatTime = (value) => {
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  const time = `${pad(date.getHours())}:${pad(date.getMinutes())}`
  const now = new Date()
  if (isSameDay(date, now)) return time
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1)
  if (isSameDay(date, yesterday)) return `昨天 ${time}`
  const monthDay = `${date.getMonth() + 1}月${date.getDate()}日 ${time}`
  return date.getFullYear() === now.getFullYear() ? monthDay : `${date.getFullYear()}年${monthDay}`
}

const formattedTime = computed(() => formatTime(props.msg.createTime))
</script>

<style scoped>
.message {
  display: flex;
  gap: 12px;
  margin-bottom: 24px;
  align-items: flex-start;
}

.message.user {
  flex-direction: row-reverse;
}

.message-avatar {
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
}

.message.assistant .message-avatar {
  background: var(--el-color-primary-light-9);
  color: var(--brand-primary);
}

.message.user .message-avatar {
  background: transparent;
}

.user-avatar {
  background: #409eff;
  color: #ffffff;
  font-size: 14px;
  font-weight: 500;
}

.message-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.message.user .message-body {
  align-items: flex-end;
}

/* AI 消息：无气泡，正文直接排版 */
.message.assistant .message-content {
  padding: 4px 0;
}

/* 流式输出中的光标：跟随最后一段正文 */
.message-content.streaming .markdown-body :deep(p:last-child)::after,
.message-content.streaming .markdown-body :deep(li:last-child)::after {
  content: '▍';
  margin-left: 2px;
  color: #409eff;
  animation: cursorBlink 1s step-end infinite;
}

@keyframes cursorBlink {
  50% {
    opacity: 0;
  }
}

.message-loading {
  padding: 4px 0;
}

.loading-dots {
  display: inline-block;
  font-size: 14px;
  color: #909399;
  animation: dotPulse 1.5s infinite;
}

@keyframes dotPulse {
  0%, 60%, 100% {
    opacity: 0.35;
  }
  30% {
    opacity: 1;
  }
}

.message-stopped {
  margin-top: 6px;
  font-size: 12px;
  color: #909399;
}

/* 用户消息：品牌蓝气泡右对齐 */
.message.user .message-content {
  background: var(--brand-primary);
  border-radius: 14px;
  padding: 10px 16px;
  max-width: 70%;
}

/* 发送时间：气泡下方右对齐的浅灰小字 */
.message-time {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1;
  color: #a8abb2;
}

.markdown-body {
  font-size: 15px;
  line-height: 1.75;
  color: var(--brand-text-main);
  font-weight: 400;
  word-break: break-word;
}

/* ---- 小标题：左侧色条 + 加粗，制造层级感 ---- */
.markdown-body :deep(h1),
.markdown-body :deep(h2),
.markdown-body :deep(h3),
.markdown-body :deep(h4) {
  margin-top: 18px;
  margin-bottom: 10px;
  font-weight: 600;
  line-height: 1.4;
}
.markdown-body :deep(h3),
.markdown-body :deep(h4) {
  padding-left: 10px;
  border-left: 3px solid var(--brand-primary);
  color: var(--brand-text-main);
}
.markdown-body :deep(h1) { font-size: 20px; }
.markdown-body :deep(h2) { font-size: 17px; }
.markdown-body :deep(h3) { font-size: 15px; }
.markdown-body :deep(h4) { font-size: 14px; }

.markdown-body :deep(p) {
  margin: 0 0 10px;
}

.markdown-body :deep(p:last-child) {
  margin-bottom: 0;
}

/* ---- 列表：更大间距，营造层次 ---- */
.markdown-body :deep(ol),
.markdown-body :deep(ul) {
  margin: 6px 0 12px;
  padding-left: 22px;
}
.markdown-body :deep(ol) { list-style-type: decimal; }
.markdown-body :deep(ul) { list-style-type: disc; }

.markdown-body :deep(li) {
  margin-bottom: 6px;
  line-height: 1.75;
}
.markdown-body :deep(li > ol),
.markdown-body :deep(li > ul) {
  margin: 4px 0;
}

/* ---- 加粗强调 ---- */
.markdown-body :deep(strong) {
  font-weight: 600;
  color: #303133;
}

/* ---- 分隔线 ---- */
.markdown-body :deep(hr) {
  border: none;
  border-top: 1px dashed #dcdfe6;
  margin: 16px 0;
}

/* ---- 引用块：三种语义卡（警告/提示/默认） ---- */
.markdown-body :deep(blockquote) {
  margin: 10px 0 12px;
  padding: 10px 14px;
  border-left: 3px solid var(--brand-primary);
  border-radius: var(--brand-radius-sm);
  color: var(--brand-text-regular);
  line-height: 1.75;
}
.markdown-body :deep(blockquote.blockquote-warn) {
  border-left-color: #f56c6c;
  background: #fef0f0;
  color: #6b3333;
}
.markdown-body :deep(blockquote.blockquote-warn strong) {
  color: #c45656;
}
.markdown-body :deep(blockquote.blockquote-tip) {
  border-left-color: #67c23a;
  background: #f0f9eb;
  color: #4a7a2f;
}
.markdown-body :deep(blockquote.blockquote-tip strong) {
  color: #5d8e3f;
}
.markdown-body :deep(blockquote.blockquote-info) {
  border-left-color: #409eff;
  background: #ecf5ff;
  color: #405973;
}
.markdown-body :deep(blockquote.blockquote-info strong) {
  color: #409eff;
}

.markdown-body :deep(code) {
  background: rgba(0, 0, 0, 0.06);
  padding: 1px 5px;
  border-radius: 4px;
  font-size: 13px;
}

.markdown-body :deep(pre) {
  background: #f6f8fa;
  padding: 10px 12px;
  border-radius: 8px;
  overflow-x: auto;
  margin: 0 0 8px;
}

.markdown-body :deep(pre code) {
  background: transparent;
  padding: 0;
}

.markdown-body :deep(a) {
  color: #409eff;
  text-decoration: none;
  border-bottom: 1px solid rgba(64, 158, 255, 0.4);
}

.message.user .markdown-body {
  color: #ffffff;
}

.message.user .markdown-body :deep(h3),
.message.user .markdown-body :deep(h4) {
  border-left-color: rgba(255, 255, 255, 0.6);
  color: #ffffff;
}

.message.user .markdown-body :deep(a) {
  color: #ffffff;
  border-bottom-color: rgba(255, 255, 255, 0.6);
}

.message.user .markdown-body :deep(code) {
  background: rgba(255, 255, 255, 0.2);
}

/* 深度研判：工具调用时间线与风险徽章 */
.agent-timeline {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 10px;
  padding: 8px 12px;
  background: #f7f9fc;
  border: 1px solid #e6ebf2;
  border-radius: 8px;
}

.agent-step {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--brand-text-sub);
}

.agent-step-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #c0c4cc;
  flex-shrink: 0;
}

.agent-step-dot.done {
  background: #67c23a;
}

.agent-step-dot.failed {
  background: #f56c6c;
}

.agent-step-name {
  font-weight: 600;
  color: var(--brand-text-main);
}

.risk-badge {
  display: inline-flex;
  align-items: center;
  margin-bottom: 10px;
  padding: 6px 12px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
}

.risk-high {
  background: #fef0f0;
  color: #f56c6c;
  border: 1px solid #fde2e2;
}

.risk-medium {
  background: #fdf6ec;
  color: #e6a23c;
  border: 1px solid #faecd8;
}

.risk-low {
  background: #f0f9eb;
  color: #67c23a;
  border: 1px solid #e1f3d8;
}

.message-sources {
  margin-top: 8px;
  width: 100%;
}

.sources-header {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  font-size: 13px;
  color: #409eff;
  padding: 4px 10px;
  border-radius: 6px;
  transition: background-color 0.2s ease;
}

.sources-header:hover {
  background: #ecf5ff;
}

.sources-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 500;
}

.sources-arrow {
  color: #a0cfff;
}

.sources-list {
  margin-top: 10px;
  display: grid;
  /* auto-fit 避免宽屏下留下不可见的空轨道；最小宽度下调，减少窄容器下的拥挤 */
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 8px;
}

.source-card {
  padding: 10px 12px;
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  background: var(--brand-bg-card);
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
  min-width: 0;
}

.source-card.clickable {
  cursor: pointer;
}

.source-card:hover {
  border-color: var(--brand-primary-light);
  box-shadow: var(--brand-shadow);
}

.source-card.clickable:hover .source-card-title {
  color: var(--brand-primary);
}

.source-card-top {
  display: flex;
  align-items: center;
  gap: 6px;
}

.source-badge {
  padding: 1px 6px;
  font-size: 11px;
  line-height: 16px;
  border-radius: 4px;
  flex-shrink: 0;
}

.source-badge.is-knowledge {
  color: #4a7a2f;
  background: #f0f9eb;
}

.source-badge.is-case {
  color: #b88230;
  background: #fdf6ec;
}

.source-category {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11px;
  color: var(--brand-text-sub);
}

.source-score {
  margin-left: auto;
  font-size: 11px;
  color: var(--brand-text-sub);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  flex-shrink: 0;
}

.source-card-title {
  margin-top: 6px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--brand-text-main);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.source-card-snippet {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--brand-text-sub);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.score-track {
  height: 3px;
  margin-top: 8px;
  border-radius: 999px;
  background: var(--brand-bg-hover);
  overflow: hidden;
}

.score-fill {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--brand-primary-light);
}

.message-no-evidence {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  padding: 6px 10px;
  border-radius: 6px;
  background: #fdf6ec;
  font-size: 12px;
  color: #b88230;
}

.message-degraded {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  padding: 2px 8px;
  border-radius: 6px;
  background: #fdf6ec;
  font-size: 12px;
  color: #e6a23c;
}

/* ---- 回答操作：复制 / 重新生成 ---- */
.message-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-top: 4px;
  margin-left: -6px;
}

.message-actions .action-btn {
  font-size: 12px;
  color: var(--brand-text-sub);
}

.message-actions .action-btn:hover {
  color: var(--brand-primary);
}

.message-actions .action-btn :deep(.el-icon) {
  margin-right: 3px;
}

/* ---- 正文引用角标 ---- */
.markdown-body :deep(.cite-badge) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 15px;
  height: 15px;
  margin: 0 1px;
  padding: 0 3px;
  font-size: 10px;
  line-height: 1;
  font-weight: 600;
  color: var(--brand-primary);
  background: var(--el-color-primary-light-9);
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 4px;
  vertical-align: super;
  cursor: pointer;
  user-select: none;
  transition: all 0.15s;
}

.markdown-body :deep(.cite-badge:hover) {
  color: #fff;
  background: var(--brand-primary);
  border-color: var(--brand-primary);
}
</style>
