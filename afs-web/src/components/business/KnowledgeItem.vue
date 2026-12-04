<template>
  <div
    class="knowledge-item"
    :class="{ expanded: expanded }"
    :data-knowledge-id="item.id"
  >
    <div class="knowledge-item-header" @click="$emit('toggle')">
      <div class="knowledge-item-main">
        <h3 class="knowledge-item-title">{{ item.title || '无标题' }}</h3>
        <div class="knowledge-item-meta">
          <el-tag :type="categoryTagType" size="small">{{ item.category }}</el-tag>
          <el-tag :type="statusTagType" size="small">{{ displayStatus }}</el-tag>
          <el-tag v-if="isAdmin && item.vectorStatus" :type="vectorStatusPresentation.tagType" size="small" effect="plain">
            {{ vectorStatusPresentation.text }}
          </el-tag>
        </div>
      </div>
      <div class="knowledge-item-right">
        <span v-if="itemTime" class="knowledge-item-time">{{ itemTime }}</span>
        <el-button class="item-action" type="primary" link size="small" :icon="Edit" @click.stop="$emit('edit', item)">编辑</el-button>
        <el-button v-if="isAdmin" class="item-action" type="danger" link size="small" :icon="Delete" @click.stop="$emit('delete', item.id)">删除</el-button>
        <el-icon class="expand-icon">
          <ArrowUp v-if="expanded" />
          <ArrowDown v-else />
        </el-icon>
      </div>
    </div>
    <div v-show="!expanded" class="knowledge-item-summary">
      {{ summary }}
    </div>
    <div v-show="expanded" class="knowledge-item-content">
      <pre>{{ item.content }}</pre>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { ArrowDown, ArrowUp, Edit, Delete } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { getVectorStatusPresentation } from '@/utils/vectorStatus'

const props = defineProps({
  item: { type: Object, required: true },
  expanded: { type: Boolean, default: false },
  statusText: { type: String, default: '' }
})

defineEmits(['toggle', 'edit', 'delete'])

const isAdmin = computed(() => useUserStore().isAdmin)

const summary = computed(() => {
  if (!props.item.content) return ''
  return props.item.content.length > 150
    ? props.item.content.substring(0, 150) + '...'
    : props.item.content
})

const categoryTagType = computed(() => {
  const map = {
    '防范技巧': 'success',
    '诈骗类型': 'danger',
    '应对方法': 'warning',
    '文档资料': 'info'
  }
  return map[props.item.category] || ''
})

const statusTagType = computed(() => {
  const map = {
    'DRAFT': 'info',
    'PENDING_REVIEW': 'warning',
    'ACTIVE': 'success',
    'REJECTED': 'danger'
  }
  return map[props.item.status] || 'success'
})

const displayStatus = computed(() => {
  return props.statusText || '已发布'
})

// 更新时间（缺失时回退创建时间），统一到天，弱化展示
const itemTime = computed(() => {
  const raw = props.item.updateTime || props.item.createTime
  if (!raw) return ''
  const date = new Date(String(raw).replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) return ''
  const pad = n => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
})

// 向量化处理状态（管理员可见）：异步入库任务的进度反馈
const vectorStatusPresentation = computed(() =>
  getVectorStatusPresentation(props.item.vectorStatus)
)
</script>

<style scoped>
.knowledge-item {
  border-radius: var(--brand-radius);
  border: 1px solid var(--brand-border-color-lighter);
  transition: all 0.3s ease;
  overflow: hidden;
}

.knowledge-item:hover {
  border-color: var(--brand-primary);
  box-shadow: var(--brand-shadow);
}

.knowledge-item.expanded {
  border-color: var(--brand-primary);
}

/* 从问答来源跳转过来时短暂高亮，帮助定位 */
.knowledge-item.is-flash {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.16);
  animation: knowFlash 2s ease-out;
}

@keyframes knowFlash {
  0% { background-color: rgba(64, 158, 255, 0.12); }
  100% { background-color: transparent; }
}

.knowledge-item-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  padding: 14px 18px;
  cursor: pointer;
  background: var(--brand-bg-card);
  transition: background 0.2s ease;
}

.knowledge-item-header:hover {
  background: var(--brand-bg-hover);
}

.knowledge-item-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.knowledge-item-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.knowledge-item-title {
  margin: 0;
  font-size: 15px;
  font-weight: 500;
  color: var(--brand-text-main);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.knowledge-item-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.knowledge-item-time {
  font-size: 12px;
  color: var(--brand-text-sub);
  font-variant-numeric: tabular-nums;
}

/* 编辑/删除默认隐藏，hover 或展开时才出现，减少列表噪音 */
.item-action {
  opacity: 0;
  transition: opacity 0.2s ease;
}

.knowledge-item:hover .item-action,
.knowledge-item.expanded .item-action {
  opacity: 1;
}

@media (hover: none) {
  .item-action {
    opacity: 1;
  }
}

.expand-icon {
  font-size: 14px;
  color: #909399;
  margin-left: 8px;
  transition: transform 0.3s ease;
}

.knowledge-item-summary {
  padding: 12px 18px;
  font-size: 13px;
  color: var(--brand-text-regular);
  line-height: 1.75;
  background: white;
  border-top: 1px solid var(--brand-border-color-lighter);
}

.knowledge-item-content {
  padding: 18px;
  background: white;
  border-top: 1px solid var(--brand-border-color-lighter);
}

.knowledge-item-content pre {
  margin: 0;
  font-size: 14px;
  line-height: 1.8;
  color: #262626;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;
}
</style>
