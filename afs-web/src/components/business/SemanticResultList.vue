<template>
  <div class="semantic-results">
    <h3>语义搜索结果</h3>
    <el-card v-for="(r, idx) in results" :key="idx" class="semantic-card" shadow="hover">
      <div class="semantic-header">
        <el-tag :type="r.type === 'knowledge' ? 'success' : 'warning'" size="small">
          {{ sourceLabel(r) }}
        </el-tag>
        <span class="semantic-title">{{ r.title || '无标题' }}</span>
        <el-tag v-if="r.category" size="small" type="info">{{ r.category }}</el-tag>
        <span class="semantic-score">{{ scoreLabel(r.score) }}</span>
      </div>
      <div class="semantic-content">{{ r.content }}</div>
    </el-card>
  </div>
</template>

<script setup>
defineProps({
  results: { type: Array, default: () => [] }
})

/**
 * 展示来源标签：优先使用后端返回的中文 source，
 * 缺失时根据 type 回退到通用文案。
 */
const sourceLabel = (r) => {
  if (r.source && r.source !== '未知来源') return r.source
  return r.type === 'knowledge' ? '知识库' : '案例库'
}

/**
 * 展示相关度：分数为负（未取得可信分数）时显示占位符。
 */
const scoreLabel = (score) => {
  if (typeof score !== 'number' || score < 0) return '相关度: —'
  return `相似度: ${(score * 100).toFixed(1)}%`
}
</script>

<style scoped>
.semantic-results h3 {
  margin-bottom: 16px;
  color: #333;
}

.semantic-card {
  margin-bottom: 12px;
  border-radius: 8px;
}

.semantic-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.semantic-title {
  font-weight: 600;
  color: #333;
}

.semantic-score {
  margin-left: auto;
  color: #999;
  font-size: 12px;
}

.semantic-content {
  color: #666;
  line-height: 1.6;
  max-height: 120px;
  overflow-y: auto;
  white-space: pre-wrap;
}
</style>
