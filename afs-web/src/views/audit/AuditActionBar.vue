<template>
  <div class="audit-actions">
    <el-input
      v-model="localComment"
      type="textarea"
      :rows="2"
      placeholder="审核意见（可选）"
    />
    <div class="action-buttons">
      <el-button
        type="success"
        :loading="loading"
        :disabled="loading"
        @click="$emit('approve')"
      >通过</el-button>
      <el-button
        type="danger"
        :loading="loading"
        :disabled="loading"
        @click="$emit('reject')"
      >拒绝</el-button>
    </div>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'

const props = defineProps({
  comment: { type: String, default: '' },
  loading: { type: Boolean, default: false }
})

const emit = defineEmits(['approve', 'reject', 'update:comment'])

// 本地 ref 驱动 input，emit update:comment 回父组件做双向同步
const localComment = ref(props.comment)
watch(() => props.comment, (val) => { localComment.value = val })
watch(localComment, (val) => { emit('update:comment', val) })
</script>

<style scoped>
.audit-actions {
  margin-top: 12px;
}

.action-buttons {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 10px;
}
</style>
