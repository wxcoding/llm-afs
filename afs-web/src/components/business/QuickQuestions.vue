<template>
  <div class="welcome-tip">
    <div class="welcome-hero">
      <h2 class="welcome-title">
        <ShieldIcon :size="24" class="title-icon" />
        防诈骗问答助手
      </h2>
      <p class="welcome-sub">{{ subtitle }}</p>
    </div>

    <div class="urgent-banner" role="alert">
      <el-icon :size="15" class="urgent-icon"><WarningFilled /></el-icon>
      <span class="urgent-text">疑似诈骗？立即停止转账并保存证据</span>
      <a class="urgent-call" href="tel:96110" aria-label="拨打反诈专线 96110">
        <el-icon :size="13"><Phone /></el-icon>
        拨打 96110
      </a>
    </div>

    <div class="question-groups">
      <div v-for="group in groups" :key="group.label" class="question-group">
        <div class="group-label">{{ group.label }}</div>
        <div class="group-cards">
          <div
            v-for="q in group.questions"
            :key="q"
            class="q-card"
            @click="$emit('select', q)"
          >
            <el-icon :size="14" class="q-icon"><component :is="group.icon" /></el-icon>
            <span class="q-text">{{ q }}</span>
            <el-icon class="q-arrow"><ArrowRight /></el-icon>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { WarningFilled, ArrowRight, Phone } from '@element-plus/icons-vue'
import ShieldIcon from '@/components/common/ShieldIcon.vue'

const props = defineProps({
  groups: { type: Array, default: () => [] },
  mode: { type: String, default: 'chat' }
})

defineEmits(['select'])

const subtitle = computed(() =>
  props.mode === 'agent'
    ? '粘贴可疑短信、聊天记录或链接，进行多步风险研判'
    : '基于专业反诈知识库，为您解答各类诈骗手法与应对方法'
)
</script>

<style scoped>
.welcome-tip {
  max-width: 640px;
  margin: 0 auto;
  padding: 32px 20px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 24px;
}

/* 顶部品牌区 */
.welcome-hero {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  text-align: center;
}

.welcome-title {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  font-size: 20px;
  font-weight: 600;
  color: var(--brand-text-main);
  margin: 0;
}

.title-icon {
  color: var(--brand-primary);
}

.welcome-sub {
  font-size: 13px;
  color: var(--brand-text-sub);
  margin: 0;
}

/* 紧急求助细条：浅底 + 左侧红条，右侧可拨打的实心按钮 */
.urgent-banner {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 12px 9px 14px;
  border-radius: 8px;
  background: var(--el-color-danger-light-9);
  border: 1px solid var(--el-color-danger-light-7);
  border-left: 3px solid var(--brand-danger);
}

.urgent-icon {
  color: var(--brand-danger);
  flex-shrink: 0;
}

.urgent-text {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--brand-text-regular);
}

.urgent-call {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 12px;
  border-radius: 999px;
  background: var(--brand-danger);
  color: var(--brand-bg-card);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.3px;
  flex-shrink: 0;
  white-space: nowrap;
  text-decoration: none;
  transition: background-color 0.2s;
}

.urgent-call:hover {
  background: var(--el-color-danger-dark-2);
}

/* 分组快捷问题 */
.question-groups {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.group-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--brand-text-sub);
  margin-bottom: 8px;
}

.group-cards {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.q-card {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color);
  border-radius: 8px;
  font-size: 14px;
  color: var(--brand-text-main);
  cursor: pointer;
  transition: all 0.2s;
}

.q-card:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  box-shadow: 0 2px 8px rgba(64, 158, 255, 0.15);
  transform: translateY(-1px);
}

.q-icon {
  color: var(--brand-primary);
  flex-shrink: 0;
}

.q-arrow {
  color: var(--brand-text-placeholder);
  font-size: 12px;
  flex-shrink: 0;
  transition: color 0.2s;
}

.q-card:hover .q-arrow {
  color: var(--brand-primary);
}
</style>
