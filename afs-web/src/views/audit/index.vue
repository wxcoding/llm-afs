<template>
  <div class="audit-page">
    <PageHeader title="知识审核" description="处理用户提交的知识与案例，通过后进入知识库">
      <template #actions>
        <div class="header-stats">
          <span class="stat"><b>{{ knowledgeAudits.length }}</b> 条知识</span>
          <span class="stat-divider"></span>
          <span class="stat"><b>{{ caseAudits.length }}</b> 条案例</span>
        </div>
      </template>
    </PageHeader>

    <div v-loading="loading" class="audit-workspace">
      <!-- 左侧：待审列表 -->
      <aside class="audit-side">
        <div class="side-tabs">
          <button :class="['side-tab', { active: type === 'knowledge' }]" @click="switchType('knowledge')">
            知识 <span class="tab-count">{{ knowledgeAudits.length }}</span>
          </button>
          <button :class="['side-tab', { active: type === 'case' }]" @click="switchType('case')">
            案例 <span class="tab-count">{{ caseAudits.length }}</span>
          </button>
        </div>

        <div class="batch-bar">
          <template v-if="selectedIds.length">
            <span class="batch-count">已选 {{ selectedIds.length }} 项</span>
            <div class="batch-actions">
              <el-button size="small" type="success" plain :loading="batching" @click="batchApprove">批量通过</el-button>
              <el-button size="small" type="danger" plain :loading="batching" @click="batchReject">批量拒绝</el-button>
            </div>
          </template>
          <template v-else>
            <el-checkbox
              :model-value="allSelected"
              :indeterminate="someSelected"
              :disabled="currentList.length === 0"
              @change="toggleSelectAll"
            >全选</el-checkbox>
            <span class="batch-hint">勾选可批量处理</span>
          </template>
        </div>

        <div class="audit-list">
          <div v-if="currentList.length === 0" class="side-empty">
            <EmptyState
              :image-size="72"
              :description="type === 'knowledge' ? '暂无待审核的知识' : '暂无待审核的案例'"
            />
          </div>
          <div
            v-for="(item, index) in currentList"
            :key="item.id"
            :class="['audit-item', { active: currentId === item.id }]"
            @click="selectItem(item.id)"
          >
            <el-checkbox
              class="item-check"
              :model-value="selectedIds.includes(item.id)"
              @click.stop
              @change="(val) => toggleSelect(item.id, val)"
            />
            <div class="item-main">
              <div class="item-title">{{ item.title || '无标题' }}</div>
              <div class="item-meta">
                <span class="item-tag">
                  {{ type === 'knowledge' ? (item.category || '未分类') : (item.type || '案例') }}
                </span>
                <span class="item-time">{{ formatTime(item.submitTime) }}</span>
              </div>
            </div>
            <span class="item-index">{{ index + 1 }}</span>
          </div>
        </div>
      </aside>

      <!-- 右侧：全文详情 + 底部操作条 -->
      <section class="audit-detail">
        <template v-if="currentItem">
          <div class="detail-head">
            <div class="detail-title-wrap">
              <span class="detail-title">{{ currentItem.title || '无标题' }}</span>
              <el-tag type="warning" effect="light" size="small">待审核</el-tag>
            </div>
            <div class="detail-meta">
              <span>
                {{ type === 'knowledge' ? '分类' : '类型' }}：
                {{ type === 'knowledge' ? (currentItem.category || '未分类') : (currentItem.type || '—') }}
              </span>
              <span>提交时间：{{ formatTime(currentItem.submitTime) }}</span>
            </div>
          </div>

          <div class="detail-body">
            <p class="detail-content">{{ currentItem.content }}</p>
            <div v-if="type === 'case' && currentItem.tips" class="detail-tips">
              <strong>防范提示：</strong>{{ currentItem.tips }}
            </div>
          </div>

          <div class="detail-actions">
            <el-input
              v-model="comment"
              type="textarea"
              :rows="2"
              resize="none"
              placeholder="审核意见（可选）"
              class="comment-input"
            />
            <div class="action-buttons">
              <span class="kbd-hint">J/K 切换 · A 通过 · R 拒绝</span>
              <el-button type="success" :loading="submitting" :disabled="submitting" @click="approveCurrent">
                通过
              </el-button>
              <el-button type="danger" :loading="submitting" :disabled="submitting" @click="rejectCurrent">
                拒绝
              </el-button>
            </div>
          </div>
        </template>
        <div v-else class="detail-empty">
          <EmptyState :image-size="96" description="选择左侧一条待审内容开始审核" />
        </div>
      </section>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getPendingAudits, approveAudit as approveKnowledge, rejectAudit as rejectKnowledge } from '@/api/knowledge'
import { getPendingCaseAudits, approveCaseAudit, rejectCaseAudit } from '@/api/cases'
import { useUserStore } from '@/stores/user'

const userStore = useUserStore()

const type = ref('knowledge')
const knowledgeAudits = ref([])
const caseAudits = ref([])
const loading = ref(false)
const currentId = ref(null)
const selectedIds = ref([])
const comment = ref('')
const submitting = ref(false)
const batching = ref(false)

const currentList = computed(() => (type.value === 'knowledge' ? knowledgeAudits.value : caseAudits.value))
const currentItem = computed(() => currentList.value.find((item) => item.id === currentId.value) || null)
const allSelected = computed(
  () => currentList.value.length > 0 && selectedIds.value.length === currentList.value.length
)
const someSelected = computed(() => selectedIds.value.length > 0 && !allSelected.value)

const formatTime = (time) => {
  if (!time) return ''
  const date = new Date(time)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleString('zh-CN')
}

const loadKnowledge = async () => {
  try {
    const res = await getPendingAudits()
    knowledgeAudits.value = res.data || []
  } catch (error) {
    console.error('加载知识审核列表失败:', error)
  }
}

const loadCases = async () => {
  try {
    const res = await getPendingCaseAudits()
    caseAudits.value = res.data || []
  } catch (error) {
    console.error('加载案例审核列表失败:', error)
  }
}

const loadAll = async () => {
  loading.value = true
  await Promise.all([loadKnowledge(), loadCases()])
  loading.value = false
}

const reloadCurrent = async () => {
  if (type.value === 'knowledge') await loadKnowledge()
  else await loadCases()
}

// 选中项被移除后，按原位置优先选中相邻条目
const pickAfterRemoval = (prevIndex) => {
  const list = currentList.value
  if (list.length === 0) {
    currentId.value = null
    return
  }
  const nextIndex = Math.min(Math.max(prevIndex, 0), list.length - 1)
  currentId.value = list[nextIndex].id
}

const ensureSelection = () => {
  const list = currentList.value
  if (list.length === 0) {
    currentId.value = null
    return
  }
  if (!list.some((item) => item.id === currentId.value)) {
    currentId.value = list[0].id
  }
}

const selectItem = (id) => {
  if (currentId.value !== id) comment.value = ''
  currentId.value = id
}

const switchType = (nextType) => {
  if (type.value === nextType) return
  type.value = nextType
  selectedIds.value = []
  comment.value = ''
  ensureSelection()
}

// 统一审核动作：按当前类型分派到对应接口
const approveOne = (id, remark) =>
  type.value === 'knowledge'
    ? approveKnowledge(id, userStore.userId, remark)
    : approveCaseAudit(id, userStore.userId, remark)

const rejectOne = (id, remark) =>
  type.value === 'knowledge'
    ? rejectKnowledge(id, userStore.userId, remark)
    : rejectCaseAudit(id, userStore.userId, remark)

const approveCurrent = async () => {
  if (!currentItem.value || submitting.value || batching.value) return
  const id = currentItem.value.id
  const prevIndex = currentList.value.findIndex((item) => item.id === id)
  submitting.value = true
  try {
    await approveOne(id, comment.value)
    ElMessage.success('审核通过')
    await reloadCurrent()
    pickAfterRemoval(prevIndex)
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

const rejectCurrent = async () => {
  if (!currentItem.value || submitting.value || batching.value) return
  try {
    await ElMessageBox.confirm('确认拒绝该条审核？', '提示', { type: 'warning' })
  } catch {
    return
  }
  const id = currentItem.value.id
  const prevIndex = currentList.value.findIndex((item) => item.id === id)
  submitting.value = true
  try {
    await rejectOne(id, comment.value)
    ElMessage.success('已拒绝')
    await reloadCurrent()
    pickAfterRemoval(prevIndex)
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

const toggleSelect = (id, checked) => {
  if (checked) {
    if (!selectedIds.value.includes(id)) selectedIds.value = [...selectedIds.value, id]
  } else {
    selectedIds.value = selectedIds.value.filter((item) => item !== id)
  }
}

const toggleSelectAll = (checked) => {
  selectedIds.value = checked ? currentList.value.map((item) => item.id) : []
}

const batchSubmit = async (action, label) => {
  if (!selectedIds.value.length || batching.value) return
  try {
    await ElMessageBox.confirm(`确认批量${label} ${selectedIds.value.length} 条？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  batching.value = true
  const ids = [...selectedIds.value]
  const results = await Promise.allSettled(ids.map((id) => action(id, '')))
  const okCount = results.filter((r) => r.status === 'fulfilled').length
  const failCount = ids.length - okCount
  if (okCount > 0) ElMessage.success(`已${label} ${okCount} 条${failCount ? `，失败 ${failCount} 条` : ''}`)
  selectedIds.value = []
  await reloadCurrent()
  ensureSelection()
  batching.value = false
}

const batchApprove = () => batchSubmit(approveOne, '通过')
const batchReject = () => batchSubmit(rejectOne, '拒绝')

const moveCurrent = (delta) => {
  const list = currentList.value
  if (list.length === 0) return
  const index = list.findIndex((item) => item.id === currentId.value)
  const nextIndex = Math.min(Math.max(index + delta, 0), list.length - 1)
  if (nextIndex !== index) selectItem(list[nextIndex].id)
}

// 键盘快捷键：J/K 切换条目，A 通过，R 拒绝；输入框聚焦时不拦截
const handleKeydown = (event) => {
  const tag = (event.target?.tagName || '').toLowerCase()
  if (tag === 'input' || tag === 'textarea' || event.target?.isContentEditable) return
  if (event.ctrlKey || event.metaKey || event.altKey) return
  const key = event.key.toLowerCase()
  if (key === 'j') {
    event.preventDefault()
    moveCurrent(1)
  } else if (key === 'k') {
    event.preventDefault()
    moveCurrent(-1)
  } else if (key === 'a') {
    event.preventDefault()
    approveCurrent()
  } else if (key === 'r') {
    event.preventDefault()
    rejectCurrent()
  }
}

onMounted(async () => {
  await loadAll()
  ensureSelection()
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
})
</script>

<style scoped>
.audit-page {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 100px);
  min-height: 480px;
}

.header-stats {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: var(--brand-text-sub);
}

.header-stats .stat b {
  color: var(--brand-primary);
  font-size: 15px;
}

.header-stats .stat-divider {
  width: 1px;
  height: 12px;
  background: var(--brand-border-color);
}

.audit-workspace {
  flex: 1;
  min-height: 0;
  display: flex;
  gap: 12px;
}

/* ---- 左侧列表 ---- */
.audit-side {
  width: 300px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius-lg);
  overflow: hidden;
}

.side-tabs {
  display: flex;
  padding: 10px 10px 0;
  gap: 8px;
  border-bottom: 1px solid var(--brand-border-color-lighter);
}

.side-tab {
  flex: 1;
  border: none;
  background: transparent;
  padding: 8px 0 10px;
  font-size: 14px;
  color: var(--brand-text-sub);
  cursor: pointer;
  border-bottom: 2px solid transparent;
  transition: color 0.2s;
}

.side-tab:hover {
  color: var(--brand-primary);
}

.side-tab.active {
  color: var(--brand-primary);
  font-weight: 600;
  border-bottom-color: var(--brand-primary);
}

.tab-count {
  display: inline-block;
  min-width: 18px;
  padding: 0 5px;
  margin-left: 2px;
  font-size: 12px;
  line-height: 18px;
  color: var(--brand-text-sub);
  background: var(--brand-bg-hover);
  border-radius: 9px;
}

.side-tab.active .tab-count {
  color: #fff;
  background: var(--brand-primary);
}

.batch-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 44px;
  padding: 6px 12px;
  border-bottom: 1px solid var(--brand-border-color-lighter);
  background: #fafbfc;
}

.batch-count {
  font-size: 13px;
  color: var(--brand-text-regular);
}

.batch-actions {
  display: flex;
  gap: 6px;
}

.batch-hint {
  font-size: 12px;
  color: var(--brand-text-placeholder);
}

.audit-list {
  flex: 1;
  overflow-y: auto;
}

.side-empty {
  padding-top: 32px;
}

.audit-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  cursor: pointer;
  border-left: 3px solid transparent;
  border-bottom: 1px solid var(--brand-border-color-lighter);
  transition: background-color 0.15s;
}

.audit-item:hover {
  background: var(--brand-bg-hover);
}

.audit-item.active {
  background: var(--el-color-primary-light-9);
  border-left-color: var(--brand-primary);
}

.item-check {
  flex-shrink: 0;
  height: auto;
  margin-right: 0;
}

.item-main {
  flex: 1;
  min-width: 0;
}

.item-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--brand-text-main);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--brand-text-sub);
}

.item-tag {
  max-width: 120px;
  padding: 0 6px;
  line-height: 18px;
  border-radius: var(--brand-radius-sm);
  color: var(--brand-primary);
  background: var(--el-color-primary-light-9);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item-index {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--brand-text-placeholder);
}

/* ---- 右侧详情 ---- */
.audit-detail {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--brand-bg-card);
  border: 1px solid var(--brand-border-color-lighter);
  border-radius: var(--brand-radius-lg);
  overflow: hidden;
}

.detail-head {
  padding: 16px 20px 12px;
  border-bottom: 1px solid var(--brand-border-color-lighter);
}

.detail-title-wrap {
  display: flex;
  align-items: center;
  gap: 10px;
}

.detail-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--brand-text-main);
}

.detail-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 8px;
  font-size: 13px;
  color: var(--brand-text-sub);
}

.detail-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px;
}

.detail-content {
  margin: 0;
  font-size: 14px;
  line-height: 1.8;
  color: var(--brand-text-main);
  white-space: pre-wrap;
  word-break: break-word;
}

.detail-tips {
  margin-top: 16px;
  padding: 10px 14px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--brand-text-regular);
  background: var(--brand-bg-hover);
  border-left: 3px solid var(--brand-warning);
  border-radius: var(--brand-radius-sm);
}

/* 底部固定操作条 */
.detail-actions {
  flex-shrink: 0;
  padding: 12px 20px 14px;
  border-top: 1px solid var(--brand-border-color-lighter);
  background: #fafbfc;
}

.comment-input :deep(.el-textarea__inner) {
  font-size: 13px;
}

.action-buttons {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 10px;
}

.kbd-hint {
  margin-right: auto;
  font-size: 12px;
  color: var(--brand-text-placeholder);
}

.detail-empty {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
}

@media (max-width: 860px) {
  .audit-page {
    height: auto;
    min-height: 0;
  }

  .audit-workspace {
    flex-direction: column;
  }

  .audit-side {
    width: 100%;
    max-height: 44vh;
  }

  .audit-detail {
    min-height: 320px;
  }
}
</style>
