<template>
  <div class="filter-bar">
    <div class="filter-left">
      <slot name="left" />
    </div>
    <div class="filter-right">
      <slot name="right" />
    </div>
  </div>
</template>

<script setup>
</script>

<style scoped>
.filter-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: var(--brand-bg-card);
  padding: 12px 16px;
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius);
  box-shadow: var(--brand-shadow);
  margin-bottom: 16px;
  flex-wrap: wrap;
  gap: 12px;
}

.filter-left {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}

.filter-right {
  display: flex;
  gap: 8px;
}
</style>
