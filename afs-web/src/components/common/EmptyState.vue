<template>
  <el-empty :description="description" :image-size="imageSize" class="empty-state">
    <slot />
  </el-empty>
</template>

<script setup>
// 全站统一空状态：统一默认描述与图标尺寸，支持默认插槽放操作按钮
defineProps({
  description: { type: String, default: '暂无数据' },
  imageSize: { type: Number, default: 100 }
})
</script>
