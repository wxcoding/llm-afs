<template>
  <div v-if="visible" class="vector-stat-bar">
    <div v-for="item in statItems" :key="item.key" class="stat-item">
      <el-tag :type="item.tagType" size="small" effect="plain">{{ item.label }}</el-tag>
      <span class="stat-count">{{ vectorStats[item.key] || 0 }}</span>
    </div>
  </div>
</template>

<script setup>
/**
 * 向量化状态统计面板。
 *
 * 两页都使用，但后端返回的 key 大小写和 statItems 定义保持原样：
 * - cases 页：vectorStats 是 { pending, processing, success, failed }（小写，后端原样返回）
 * - knowledge 页：vectorStats 是 { PENDING, PROCESSING, SUCCESS, FAILED }（大写）
 *
 * 本组件不做 key 转换，调用方自己保证 statItems.key 与 vectorStats 的实际 key 匹配。
 */
defineProps({
  /** 是否展示（通常 = isAdmin） */
  visible: { type: Boolean, default: true },
  /** 统计项定义数组 */
  statItems: { type: Array, required: true },
  /** 统计数据对象 */
  vectorStats: { type: Object, required: true }
})
</script>

<style scoped>
.vector-stat-bar {
  display: flex;
  gap: 16px;
  padding: 10px 16px;
  margin-bottom: 12px;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  box-shadow: var(--brand-shadow);
}

.stat-item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.stat-count {
  font-size: 18px;
  font-weight: 600;
  color: #303133;
  min-width: 24px;
  text-align: center;
}
</style>
