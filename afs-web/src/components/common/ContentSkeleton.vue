<template>
  <div class="content-skeleton" :class="variant">
    <div v-for="i in count" :key="i" class="sk-item">
      <el-skeleton animated>
        <template #template>
          <el-skeleton-item variant="text" style="width: 45%; height: 14px" />
          <el-skeleton-item variant="text" style="width: 100%; height: 12px; margin-top: 12px" />
          <el-skeleton-item variant="text" style="width: 82%; height: 12px; margin-top: 8px" />
          <el-skeleton-item variant="text" style="width: 30%; height: 12px; margin-top: 12px" />
        </template>
      </el-skeleton>
    </div>
  </div>
</template>

<script setup>
defineProps({
  count: { type: Number, default: 6 },
  // grid：卡片栅格；list：纵向列表
  variant: { type: String, default: 'grid' }
})
</script>

<style scoped>
.content-skeleton.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 12px;
}

.content-skeleton.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.sk-item {
  padding: 14px 16px;
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  background: var(--brand-bg-card);
}
</style>
