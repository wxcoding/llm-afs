<template>
  <div v-loading="loading" class="audit-page">
    <PageHeader
      title="知识审核"
      description="处理用户提交的知识与案例，通过后进入知识库"
    />

    <el-tabs v-model="activeTab" class="audit-tabs">
      <!-- 知识审核 -->
      <el-tab-pane label="知识审核" name="knowledge">
        <div v-if="knowledgeAudits.length === 0" class="empty-wrap">
          <el-empty description="暂无待审核的知识" />
        </div>
        <div v-else class="audit-list">
          <el-card v-for="item in knowledgeAudits" :key="'k-' + item.id" shadow="never" class="audit-card">
            <template #header>
              <div class="audit-header">
                <span class="audit-title">{{ item.title }}</span>
                <el-tag type="warning">待审核</el-tag>
              </div>
            </template>
            <div class="audit-content">
              <p><strong>分类：</strong>{{ item.category }}</p>
              <p><strong>提交时间：</strong>{{ formatTime(item.submitTime) }}</p>
              <el-divider />
              <p class="content-text">{{ item.content }}</p>
            </div>
            <AuditActionBar
              v-model:comment="item.auditComment"
              :loading="submittingId === item.id"
              @approve="handleApproveKnowledge(item)"
              @reject="handleRejectKnowledge(item)"
            />
          </el-card>
        </div>
      </el-tab-pane>

      <!-- 案例审核 -->
      <el-tab-pane label="案例审核" name="case">
        <div v-if="caseAudits.length === 0" class="empty-wrap">
          <el-empty description="暂无待审核的案例" />
        </div>
        <div v-else class="audit-list">
          <el-card v-for="item in caseAudits" :key="'c-' + item.id" shadow="never" class="audit-card">
            <template #header>
              <div class="audit-header">
                <span class="audit-title">{{ item.title }}</span>
                <el-tag type="warning">待审核</el-tag>
              </div>
            </template>
            <div class="audit-content">
              <p><strong>类型：</strong>{{ item.type }}</p>
              <p><strong>提交时间：</strong>{{ formatTime(item.submitTime) }}</p>
              <el-divider />
              <p class="content-text">{{ item.content }}</p>
              <p v-if="item.tips" class="content-text tip-text">
                <strong>防范提示：</strong>{{ item.tips }}
              </p>
            </div>
            <AuditActionBar
              v-model:comment="item.auditComment"
              :loading="submittingId === item.id"
              @approve="handleApproveCase(item)"
              @reject="handleRejectCase(item)"
            />
          </el-card>
        </div>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getPendingAudits, approveAudit as approveKnowledge, rejectAudit as rejectKnowledge } from '@/api/knowledge'
import { getPendingCaseAudits, approveCaseAudit, rejectCaseAudit } from '@/api/cases'
import { useUserStore } from '@/stores/user'
import AuditActionBar from './AuditActionBar.vue'

const userStore = useUserStore()

const activeTab = ref('knowledge')
const knowledgeAudits = ref([])
const caseAudits = ref([])
const loading = ref(false)
const submittingId = ref(null)

const loadKnowledgeAudits = async () => {
  try {
    const res = await getPendingAudits()
    knowledgeAudits.value = (res.data || []).map(item => ({ ...item, auditComment: '' }))
  } catch (error) {
    console.error('加载知识审核列表失败:', error)
  }
}

const loadCaseAudits = async () => {
  try {
    const res = await getPendingCaseAudits()
    caseAudits.value = (res.data || []).map(item => ({ ...item, auditComment: '' }))
  } catch (error) {
    console.error('加载案例审核列表失败:', error)
  }
}

const loadAll = async () => {
  loading.value = true
  await Promise.all([loadKnowledgeAudits(), loadCaseAudits()])
  loading.value = false
}

const formatTime = (time) => {
  if (!time) return ''
  return new Date(time).toLocaleString('zh-CN')
}

// 知识审核
const handleApproveKnowledge = async (item) => {
  submittingId.value = item.id
  try {
    await approveKnowledge(item.id, userStore.userId, item.auditComment)
    ElMessage.success('审核通过')
    loadKnowledgeAudits()
  } catch (e) {
  } finally {
    submittingId.value = null
  }
}

const handleRejectKnowledge = async (item) => {
  try {
    await ElMessageBox.confirm('确认拒绝该条知识审核？', '提示', { type: 'warning' })
  } catch { return }
  submittingId.value = item.id
  try {
    await rejectKnowledge(item.id, userStore.userId, item.auditComment)
    ElMessage.success('已拒绝')
    loadKnowledgeAudits()
  } catch (e) {
  } finally {
    submittingId.value = null
  }
}

// 案例审核
const handleApproveCase = async (item) => {
  submittingId.value = item.id
  try {
    await approveCaseAudit(item.id, userStore.userId, item.auditComment)
    ElMessage.success('审核通过')
    loadCaseAudits()
  } catch (e) {
  } finally {
    submittingId.value = null
  }
}

const handleRejectCase = async (item) => {
  try {
    await ElMessageBox.confirm('确认拒绝该条案例审核？', '提示', { type: 'warning' })
  } catch { return }
  submittingId.value = item.id
  try {
    await rejectCaseAudit(item.id, userStore.userId, item.auditComment)
    ElMessage.success('已拒绝')
    loadCaseAudits()
  } catch (e) {
  } finally {
    submittingId.value = null
  }
}

onMounted(() => {
  loadAll()
})
</script>

<style scoped>
.audit-page {
  padding: 0;
}

.audit-tabs {
  margin-top: -4px;
}

.empty-wrap {
  padding-top: 60px;
}

.audit-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.audit-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.audit-title {
  font-weight: 600;
  color: #303133;
  font-size: 14px;
}

.audit-content p {
  margin: 6px 0;
  color: #606266;
  font-size: 13px;
}

.content-text {
  color: #303133;
  line-height: 1.6;
}

.tip-text {
  margin-top: 10px;
  padding: 8px 12px;
  background: #f5f7fa;
  border-radius: 4px;
  font-size: 13px;
}
</style>
