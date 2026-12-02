<template>
  <div :class="['message', msg.role]">
    <div class="message-avatar">
      <ShieldIcon v-if="msg.role !== 'user'" :size="22" />
      <el-avatar v-else :size="36" :src="userAvatar" class="user-avatar">{{ userInitial }}</el-avatar>
    </div>
    <div class="message-body">
      <div v-if="loading && !msg.content" class="message-loading">
        <span class="loading-dots">正在检索知识库并生成回答...</span>
      </div>
      <div v-if="msg.content" class="message-content" :class="{ streaming: loading }">
        <div class="markdown-body" v-html="renderedContent"></div>
      </div>
      <div v-if="msg.role === 'user' && formattedTime" class="message-time">{{ formattedTime }}</div>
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
          <div v-for="(src, si) in msg.sources" :key="si" class="source-item">
            <el-tag :type="src.type === 'knowledge' ? 'success' : 'warning'" size="small">
              {{ src.type === 'knowledge' ? '知识库' : '案例库' }}
            </el-tag>
            <span class="source-title">{{ src.title || '无标题' }}</span>
            <span v-if="src.score >= 0" class="source-score">{{ (src.score * 100).toFixed(1) }}%</span>
            <span v-else class="source-score">—</span>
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
import { Collection, ArrowUp, ArrowDown, WarningFilled } from '@element-plus/icons-vue'
import MarkdownIt from 'markdown-it'
import ShieldIcon from '@/components/common/ShieldIcon.vue'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  msg: { type: Object, required: true },
  loading: { type: Boolean, default: false }
})

defineEmits(['toggle-sources'])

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
 * 根据 blockquote 内容关键词自动着色：
 * - 警告类（含 ⚠️、警告、96110、立即、危险）→ 红色警告卡
 * - 提示类（含 💡、提示、建议、方法、技巧）→ 绿色提示卡
 * - 其他 → 默认蓝色提示卡
 */
const blockquoteClassify = (text) => {
  if (/⚠️|警告|96110|立即|危险|禁止|不要|切勿/.test(text)) return 'blockquote-warn'
  if (/💡|提示|建议|方法|技巧|如何/.test(text)) return 'blockquote-tip'
  return 'blockquote-info'
}

// 在渲染阶段给每个 blockquote 注入语义 class，后续 CSS 按 class 着色
md.renderer.rules.blockquote_open = (tokens, idx, options, env, self) => {
  const classname = blockquoteClassify(env && env.blockquoteText || '')
  return `<blockquote class="${classname}">`
}

const renderedContent = computed(() => {
  const raw = props.msg.content || ''
  // 先用基础 token 遍历拿到整段 blockquote 内部文本，便于后续分类
  const tokens = md.parse(raw, {})
  md.__envBlockquote = ''
  for (let i = 0; i < tokens.length; i++) {
    const t = tokens[i]
    if (t.type === 'blockquote_open') {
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
      t.attrSet('class', blockquoteClassify(inner))
    }
  }
  return md.renderer.render(tokens, md.options, {})
})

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
  background: #ecf5ff;
  color: #409eff;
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
  background: #409eff;
  border-radius: 16px;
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
  font-size: 14px;
  line-height: 1.7;
  color: #303133;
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
  border-left: 3px solid #409eff;
  color: #303133;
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
  border-left: 3px solid #409eff;
  border-radius: 4px;
  color: #606266;
  line-height: 1.7;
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
  margin-top: 8px;
  padding-left: 8px;
}

.source-item {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
  font-size: 12px;
}

.source-title {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #606266;
}

.source-score {
  font-size: 11px;
  color: #909399;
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
</style>
