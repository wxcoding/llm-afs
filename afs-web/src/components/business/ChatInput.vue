<template>
  <div class="chat-input">
    <div class="input-card" :class="{ 'is-disabled': loading }">
      <el-input
        v-model="inputValue"
        type="textarea"
        :autosize="{ minRows: 1, maxRows: 6 }"
        resize="none"
        :placeholder="placeholder"
        :disabled="loading"
        :maxlength="4000"
        show-word-limit
        @keydown.enter.exact="handleEnter"
      />
      <div class="input-bar">
        <span class="input-tip">{{ tip }}</span>
        <button v-if="loading" class="stop-btn" title="停止生成" @click="handleStop">
          <el-icon :size="14"><VideoPause /></el-icon>
        </button>
        <button
          v-else
          class="send-btn"
          :disabled="!inputValue.trim()"
          @click="handleSend"
        >
          <el-icon :size="16"><Promotion /></el-icon>
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { Promotion, VideoPause } from '@element-plus/icons-vue'

const props = defineProps({
  loading: { type: Boolean, default: false },
  mode: { type: String, default: 'chat' }
})

const emit = defineEmits(['send', 'stop'])

const isAgent = computed(() => props.mode === 'agent')
const placeholder = computed(() =>
  isAgent.value
    ? '粘贴可疑短信、链接或聊天记录，Enter 发送，Shift+Enter 换行'
    : '输入你的问题，Enter 发送，Shift+Enter 换行'
)
const tip = computed(() => (isAgent.value ? '多步工具研判 · 结果仅供参考' : '基于防诈知识库检索增强'))

const inputValue = ref('')

// 中文输入法（IME）候选词确认时也会触发 Enter，此时不应发送消息
const handleEnter = (event) => {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  handleSend()
}

const handleSend = () => {
  if (!inputValue.value.trim() || props.loading) return
  emit('send', inputValue.value.trim())
  inputValue.value = ''
}

const handleStop = () => {
  emit('stop')
}
</script>

<style scoped>
.chat-input {
  padding: 14px 24px 22px;
  background: var(--brand-bg-card);
  border-top: 1px solid var(--brand-border-color-lighter);
}

.input-card {
  max-width: 800px;
  margin: 0 auto;
  border: 1px solid var(--brand-border-color);
  border-radius: var(--brand-radius-lg);
  background: var(--brand-bg-card);
  transition: border-color 0.2s, box-shadow 0.2s;
}

.input-card:focus-within {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.12);
}

.input-card.is-disabled {
  background: var(--brand-bg-hover);
}

.input-card :deep(.el-textarea__inner) {
  border: none;
  box-shadow: none;
  padding: 14px 16px 4px;
  font-size: 15px;
  line-height: 1.7;
  background: transparent;
  color: var(--brand-text-main);
}

.input-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 12px 10px;
}

.input-tip {
  font-size: 12px;
  color: var(--brand-text-placeholder);
}

.send-btn {
  width: 36px;
  height: 36px;
  border: none;
  border-radius: var(--brand-radius-sm);
  background: var(--brand-primary);
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.2s;
}

.send-btn:hover:not(:disabled) {
  background: var(--brand-primary-dark);
}

.stop-btn {
  width: 36px;
  height: 36px;
  border: none;
  border-radius: var(--brand-radius-sm);
  background: var(--brand-danger);
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.2s;
}

.stop-btn:hover {
  background: #f78989;
}

.send-btn:disabled {
  background: var(--el-fill-color);
  color: var(--brand-text-placeholder);
  cursor: not-allowed;
}
</style>
