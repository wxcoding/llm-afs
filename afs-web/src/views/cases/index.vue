<template>
  <div class="cases-page">
    <PageHeader
      title="案例分析"
      description="收录真实诈骗案例，支持关键词与语义检索"
    />

    <FilterBar>
      <template #left>
        <el-radio-group v-model="searchMode" size="default" @change="handleSearchModeChange">
          <el-radio-button value="keyword">关键词</el-radio-button>
          <el-radio-button value="semantic">语义</el-radio-button>
        </el-radio-group>
        <el-input
          v-model="searchKeyword"
          :placeholder="searchMode === 'semantic' ? '输入案情描述，按语义检索案例...' : '搜索案例...'"
          clearable
          style="width: 260px"
          @keyup.enter="handleSearch"
          @clear="handleSearchClear"
        >
          <template #append>
            <el-button @click="handleSearch">搜索</el-button>
          </template>
        </el-input>
        <el-select
          v-model="selectedType"
          :disabled="searchMode === 'semantic'"
          placeholder="选择类型"
          style="width: 150px"
          @change="selectType"
        >
          <el-option label="全部类型" value="" />
          <el-option
            v-for="(meta, type) in typeMeta"
            :key="type"
            :label="type"
            :value="type"
          />
        </el-select>
        <el-select
          v-model="statusFilter"
          placeholder="全部状态"
          clearable
          style="width: 140px"
        >
          <el-option-group
            v-for="group in statusGroups"
            :key="group.label"
            :label="group.label"
          >
            <el-option
              v-for="opt in group.options"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-option-group>
        </el-select>
      </template>
      <template #right>
        <el-button type="primary" :icon="Plus" @click="showAddDialog">新增案例</el-button>
      </template>
    </FilterBar>

    <!-- 向量化状态统计面板 -->
    <div v-if="isAdmin" class="vector-stat-bar">
      <div v-for="item in statItems" :key="item.key" class="stat-item">
        <el-tag :type="item.tagType" size="small" effect="plain">{{ item.label }}</el-tag>
        <span class="stat-count">{{ vectorStats[item.key] || 0 }}</span>
      </div>
    </div>

    <!-- 案例列表（关键词模式） -->
    <div v-if="searchMode === 'keyword'" class="cases-grid">
      <template v-if="filteredCases.length">
        <el-card
          v-for="c in pagedCases"
          :key="c.id"
          shadow="hover"
          class="case-card"
          @click="showDetail(c)"
        >
          <span class="type-bar" :style="{ background: typeColor(c.type) }"></span>
          <div class="card-top">
            <span
              class="type-chip"
              :style="{ color: typeColor(c.type), background: typeColor(c.type) + '14' }"
            >
              <el-icon v-if="typeMeta[c.type]?.icon"><component :is="typeMeta[c.type].icon" /></el-icon>
              {{ c.type }}
            </span>
            <div class="card-top-right">
              <el-tag
                v-if="c.status"
                :type="caseStatusPresentation(c.status).tagType"
                size="small"
                effect="plain"
              >
                {{ caseStatusPresentation(c.status).text }}
              </el-tag>
              <span v-if="isAdmin" class="card-actions" @click.stop>
                <el-button link type="primary" size="small" :icon="Edit" @click="showEditDialog(c)" />
                <el-button link type="danger" size="small" :icon="Delete" @click="handleDelete(c.id)" />
              </span>
            </div>
          </div>
          <h3 class="card-title">{{ c.title }}</h3>
          <p class="card-content">{{ c.content }}</p>
          <div v-if="c.tips" class="card-tip">
            <el-icon class="tip-icon"><WarningFilled /></el-icon>
            <span class="tip-text">{{ c.tips }}</span>
          </div>
          <div class="card-meta">
            <span v-if="c.createTime" class="meta-item">
              <el-icon><Clock /></el-icon>
              {{ formatDate(c.createTime) }}
            </span>
            <span v-if="isAdmin && c.vectorStatus" class="meta-item">
              <i
                class="meta-dot"
                :style="{ background: vectorDotColor(c.vectorStatus) }"
              ></i>
              {{ getVectorStatusPresentation(c.vectorStatus).text }}
            </span>
          </div>
        </el-card>
      </template>
      <ContentSkeleton v-else-if="loading" variant="grid" :count="6" />
      <el-card v-else shadow="never" class="empty-card">
        <EmptyState :description="searchKeyword ? '当前类型下未找到匹配的案例' : '暂无案例，点击右上角新增'" :image-size="120" />
      </el-card>
      <div v-if="filteredCases.length > pageSize" class="cases-pagination">
        <el-pagination
          v-model:current-page="currentPage"
          :page-size="pageSize"
          :total="filteredCases.length"
          layout="prev, pager, next"
          background
        />
      </div>
    </div>

    <!-- 语义搜索结果 -->
    <div v-else>
      <SemanticResultList v-if="semanticResults.length > 0" :results="semanticResults" />
      <EmptyState v-else-if="semanticSearched" description="未找到相关案例" />
      <EmptyState v-else description="输入案情描述后点击搜索，基于语义检索案例库" />
    </div>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" width="640px">
      <template #header>
        <div v-if="currentCase" class="detail-head">
          <span
            class="detail-type-chip"
            :style="{ color: typeColor(currentCase.type), background: typeColor(currentCase.type) + '14' }"
          >
            <el-icon v-if="typeMeta[currentCase.type]?.icon"><component :is="typeMeta[currentCase.type].icon" /></el-icon>
            {{ currentCase.type }}
          </span>
          <h3>{{ currentCase.title }}</h3>
        </div>
      </template>
      <div v-if="currentCase" class="case-detail">
        <section v-if="riskHits.length" class="risk-panel">
          <div class="risk-head">
            <el-icon><WarningFilled /></el-icon>
            话术拆解 · 命中 {{ riskHits.length }} 类可疑点
          </div>
          <div class="risk-tags">
            <span v-for="hit in riskHits" :key="hit" class="risk-tag">{{ hit }}</span>
          </div>
        </section>
        <section class="detail-section">
          <h4>案例经过</h4>
          <!-- 正文已转义，仅注入受控的 mark 高亮标签 -->
          <!-- eslint-disable-next-line vue/no-v-html -->
          <p class="detail-text" v-html="detailContentHtml"></p>
        </section>
        <section class="detail-section tips-box">
          <h4>防范提示</h4>
          <p class="detail-text">{{ currentCase.tips || '暂无防范提示' }}</p>
        </section>
      </div>
    </el-dialog>

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="formVisible" :title="isEdit ? '编辑案例' : '新增案例'" width="600px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="标题">
          <el-input v-model="form.title" placeholder="请输入案例标题" maxlength="50" show-word-limit />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.type" placeholder="请选择类型" style="width: 100%">
            <el-option v-for="(meta, type) in typeMeta" :key="type" :label="type" :value="type" />
          </el-select>
        </el-form-item>
        <el-form-item label="案例内容">
          <el-input v-model="form.content" type="textarea" :rows="6" placeholder="请输入案例内容" />
        </el-form-item>
        <el-form-item label="防范提示">
          <el-input v-model="form.tips" type="textarea" :rows="4" placeholder="请输入防范提示" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button v-if="isAdmin && !isEdit" :loading="submitting" @click="handleSubmitAudit">
          提交审核
        </el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">
          {{ isEdit ? '保存' : (isAdmin ? '直接发布' : '提交审核') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Phone, Connection, ChatDotRound, TrendCharts, WarningFilled, Clock, Edit, Delete } from '@element-plus/icons-vue'
import { storeToRefs } from 'pinia'
import { getAllCases, getCasesByType, addCase, updateCase, deleteCase, getVectorStatusStats, submitCaseAudit } from '@/api/cases'
import { semanticSearch } from '@/api/knowledge'
import { useUserStore } from '@/stores/user'
import FilterBar from '@/components/common/FilterBar.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import SemanticResultList from '@/components/business/SemanticResultList.vue'
import ContentSkeleton from '@/components/common/ContentSkeleton.vue'
import { getVectorStatusPresentation, getVectorDotColor } from '@/utils/vectorStatus'
import { getScamTypeColor } from '@/utils/scamTypes'

// 管理员可直接发布；普通用户新增走审核
const userStore = useUserStore()
const { isAdmin } = storeToRefs(userStore)

const route = useRoute()
const router = useRouter()

// 从问答来源卡片跳转进来时，自动打开对应案例详情
const openCaseFromQuery = () => {
  const id = Number(route.query.id)
  if (!id) return
  const target = cases.value.find(c => c.id === id)
  if (target) showDetail(target)
  router.replace({ path: '/cases' })
}


// 类型元信息：统一驱动徽章配色与图标
const typeMeta = {
  电信诈骗: { icon: Phone },
  网络诈骗: { icon: Connection },
  情感诈骗: { icon: ChatDotRound },
  投资诈骗: { icon: TrendCharts }
}

const caseStatusPresentation = status => {
  const map = {
    ACTIVE:         { text: '已发布', tagType: 'success' },
    PENDING_REVIEW: { text: '待审核', tagType: 'warning' },
    REJECTED:       { text: '已拒绝', tagType: 'danger' },
    INACTIVE:       { text: '已下线', tagType: 'info' }
  }
  return map[status] || { text: status, tagType: 'info' }
}

const typeColor = getScamTypeColor

// 向量化状态在卡片底部用色点表示，弱化标签噪音
const vectorDotColor = getVectorDotColor

const formatDate = time => {
  if (!time) return ''
  const d = new Date(time)
  if (Number.isNaN(d.getTime())) return ''
  const pad = n => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

// ---------------- 话术拆解：标记正文中的高频诈骗话术 ----------------
const RISK_RULES = [
  { keys: ['安全账户', '安全账号'], label: '要求转入「安全账户」' },
  { keys: ['验证码'], label: '索要验证码' },
  { keys: ['保证金', '手续费', '解冻费'], label: '要求先交费用' },
  { keys: ['刷单', '返利', '垫付'], label: '刷单返利诱导' },
  { keys: ['不明链接', '点击链接'], label: '诱导点击链接' },
  { keys: ['下载APP', '下载App', '安装APP'], label: '诱导下载应用' },
  { keys: ['不要告诉', '别告诉', '保密'], label: '要求对家人保密' },
  { keys: ['公检法', '检察院', '法院'], label: '冒充公检法' },
  { keys: ['转账', '汇款'], label: '涉及转账汇款' },
  { keys: ['内幕', '稳赚', '导师'], label: '投资理财诱导' }
]

const RISK_KEYS = RISK_RULES.flatMap(r => r.keys).sort((a, b) => b.length - a.length)

const RISK_PATTERN = new RegExp(
  RISK_KEYS.map(k => k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|'),
  'g'
)

const escapeHtml = text =>
  String(text || '').replace(/[&<>"']/g, c => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
  }[c]))

// 先转义再高亮，避免案例正文中的 HTML 被当作标签渲染
const highlightRisk = text =>
  escapeHtml(text).replace(RISK_PATTERN, match => `<mark class="risk-mark">${match}</mark>`)

const detailContentHtml = computed(() => highlightRisk(currentCase.value?.content))

const riskHits = computed(() => {
  const text = currentCase.value?.content || ''
  return RISK_RULES.filter(rule => rule.keys.some(key => text.includes(key))).map(rule => rule.label)
})

const cases = ref([])
const loading = ref(false)
const selectedType = ref('')
const searchKeyword = ref('')
const searchMode = ref('keyword')
const semanticResults = ref([])
const semanticSearched = ref(false)
const detailVisible = ref(false)
const formVisible = ref(false)
const isEdit = ref(false)
const submitting = ref(false)
const currentCase = ref(null)
const vectorStats = ref({ pending: 0, processing: 0, success: 0, failed: 0 })

// 向量化轮询定时器（组件级变量，onBeforeUnmount 清理）
let pollTimerInterval = null
let pollTimerFallback = null

const statItems = [
  { key: 'pending', label: '待向量化', tagType: 'info' },
  { key: 'processing', label: '向量化中', tagType: 'warning' },
  { key: 'success', label: '已索引', tagType: 'success' },
  { key: 'failed', label: '索引失败', tagType: 'danger' }
]
const form = ref({
  id: null,
  title: '',
  type: '',
  content: '',
  tips: ''
})

// 状态筛选：业务状态与索引状态分组展示，值域互不重叠
const statusFilter = ref('')
const statusGroups = [
  {
    label: '业务状态',
    options: [
      { label: '已发布', value: 'ACTIVE' },
      { label: '待审核', value: 'PENDING_REVIEW' },
      { label: '已拒绝', value: 'REJECTED' },
      { label: '已下线', value: 'INACTIVE' }
    ]
  },
  {
    label: '索引状态',
    options: [
      { label: '已索引', value: 'SUCCESS' },
      { label: '待向量化', value: 'PENDING' },
      { label: '向量化中', value: 'PROCESSING' },
      { label: '索引失败', value: 'FAILED' }
    ]
  }
]

// 关键词模式下在已加载案例内做本地过滤（关键词 + 状态）
const filteredCases = computed(() => {
  const kw = searchKeyword.value?.trim()
  const status = statusFilter.value
  return cases.value.filter(c => {
    if (status && c.status !== status && c.vectorStatus !== status) return false
    if (!kw) return true
    const lower = kw.toLowerCase()
    return (
      (c.title && c.title.toLowerCase().includes(lower)) ||
      (c.content && c.content.toLowerCase().includes(lower)) ||
      (c.tips && c.tips.toLowerCase().includes(lower)) ||
      (c.type && c.type.toLowerCase().includes(lower))
    )
  })
})

const selectType = (type) => {
  selectedType.value = type
  // 切换类型时清空语义结果，重新走关键词全量加载
  semanticResults.value = []
  semanticSearched.value = false
  loadCases()
}

const loadCases = async () => {
  loading.value = true
  try {
    const res = selectedType.value
      ? await getCasesByType(selectedType.value)
      : await getAllCases()
    if (res.success) {
      cases.value = res.data || []
    }
  } finally {
    loading.value = false
  }
}

// 前端分页：案例数量较多时避免一次性渲染全部卡片
const currentPage = ref(1)
const pageSize = ref(6)
const pagedCases = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  return filteredCases.value.slice(start, start + pageSize.value)
})
watch(filteredCases, () => {
  currentPage.value = 1
})

const loadVectorStats = async () => {
  if (!isAdmin.value) return
  try {
    const res = await getVectorStatusStats()
    if (res.success) {
      vectorStats.value = res.data || { pending: 0, processing: 0, success: 0, failed: 0 }
    }
  } catch (e) {
    // 静默失败，不影响主流程
  }
}

const handleSearchModeChange = () => {
  semanticResults.value = []
  semanticSearched.value = false
}

const handleSearchClear = () => {
  // 清空关键词后，关键词模式自动回到当前类型的全量（computed 已处理）
  // 语义模式重置搜索状态
  if (searchMode.value === 'semantic') {
    semanticResults.value = []
    semanticSearched.value = false
  }
}

const handleSearch = () => {
  if (searchMode.value === 'semantic') {
    if (!searchKeyword.value?.trim()) {
      ElMessage.warning('请输入检索内容')
      return
    }
    doSemanticSearch()
  }
  // 关键词模式靠 computed 自动过滤，不需要额外请求
}

const doSemanticSearch = async () => {
  if (!searchKeyword.value?.trim()) return
  try {
    const res = await semanticSearch(
      searchKeyword.value,
      10,
      'scamcase',
      selectedType.value || undefined
    )
    if (res.success) {
      semanticResults.value = res.data || []
      semanticSearched.value = true
    }
  } catch (e) {
    // 拦截器已统一提示错误
  }
}

const showDetail = (c) => {
  currentCase.value = c
  detailVisible.value = true
}

const showAddDialog = () => {
  isEdit.value = false
  form.value = { id: null, title: '', type: '', content: '', tips: '' }
  formVisible.value = true
}

const showEditDialog = (c) => {
  isEdit.value = true
  form.value = { id: c.id, title: c.title, type: c.type, content: c.content, tips: c.tips }
  formVisible.value = true
}

const validateForm = () => {
  if (!form.value.title || !form.value.type || !form.value.content) {
    ElMessage.warning('请填写完整信息')
    return false
  }
  return true
}

// 提交审核：普通用户新增、管理员主动送审都走这里
const submitAudit = async () => {
  await submitCaseAudit({
    caseId: null,
    title: form.value.title,
    type: form.value.type,
    content: form.value.content,
    tips: form.value.tips
  })
  ElMessage.success('已提交审核，等待管理员审批')
  formVisible.value = false
  loadCases()
}

const handleSubmitAudit = async () => {
  if (!validateForm()) return
  submitting.value = true
  try {
    await submitAudit()
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

const handleSubmit = async () => {
  if (!validateForm()) return
  submitting.value = true
  try {
    if (!isAdmin.value) {
      await submitAudit()
    } else if (isEdit.value) {
      await updateCase(form.value.id, form.value)
      ElMessage.success('更新成功')
      formVisible.value = false
      loadCases()
    } else {
      await addCase(form.value)
      ElMessage.success('添加成功')
      formVisible.value = false
      loadCases()
    }
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

const handleDelete = async (id) => {
  try {
    await ElMessageBox.confirm('确定要删除该案例吗？删除后将同时从向量库中移除。', '提示', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning'
    })
    await deleteCase(id)
    ElMessage.success('删除成功')
    loadCases()
  } catch (e) {
    if (e !== 'cancel') {
      // 拦截器已统一提示错误
    }
  }
}

onMounted(async () => {
  try {
    await loadCases()
  } catch (e) {
    // 拦截器已统一提示错误
  }
  openCaseFromQuery()
  loadVectorStats()
  // 向量化状态轮询：有待处理任务时每 3 秒刷新，全部完成后停止
  pollTimerInterval = setInterval(async () => {
    await loadVectorStats()
    const s = vectorStats.value
    if (s.pending === 0 && s.processing === 0) {
      clearInterval(pollTimerInterval)
      pollTimerInterval = null
    }
  }, 3000)
  // 1 分钟兜底清除
  pollTimerFallback = setTimeout(() => {
    if (pollTimerInterval) {
      clearInterval(pollTimerInterval)
      pollTimerInterval = null
    }
    pollTimerFallback = null
  }, 60000)
})

// 离开案例页时清理轮询，防止定时器叠加存活
onBeforeUnmount(() => {
  if (pollTimerInterval) {
    clearInterval(pollTimerInterval)
    pollTimerInterval = null
  }
  if (pollTimerFallback) {
    clearTimeout(pollTimerFallback)
    pollTimerFallback = null
  }
})
</script>

<style scoped>
.cases-page {
  padding: 0;
}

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

/* 卡片网格：宽屏 3 列、中屏 2 列、窄屏 1 列 */
.cases-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
}

@media (max-width: 1200px) {
  .cases-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.case-card {
  position: relative;
  overflow: hidden;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  transition: box-shadow 0.2s ease, transform 0.2s ease, border-color 0.2s ease;
}

/* 卡片内容纵向布局，元信息置底，保证同行卡片对齐 */
.case-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  flex: 1;
  height: 100%;
}

.case-card:hover {
  transform: translateY(-2px);
  border-color: var(--brand-primary-light) !important;
  box-shadow: var(--brand-shadow-hover) !important;
}

/* 顶部类型色条：把类型信息放到卡片边缘，替代满色标签 */
.type-bar {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
}

.empty-card {
  grid-column: 1 / -1;
}

.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.card-top-right {
  display: flex;
  align-items: center;
  gap: 6px;
}

/* 类型徽章：浅底彩字 */
.type-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  border-radius: var(--brand-radius-sm);
  font-size: 12px;
  font-weight: 500;
  line-height: 18px;
  white-space: nowrap;
}

.card-actions {
  display: flex;
  gap: 2px;
  opacity: 0;
  transition: opacity 0.2s ease;
}

.case-card:hover .card-actions {
  opacity: 1;
}

.card-title {
  margin: 0 0 8px;
  font-size: 16px;
  font-weight: 600;
  color: var(--brand-text-main);
  line-height: 1.4;
}

.card-content {
  margin: 0 0 12px;
  color: var(--brand-text-sub);
  font-size: 13px;
  line-height: 1.75;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
  flex: 1;
}

/* 防范提示：弱化成一行，不再用灰色块 */
.card-tip {
  display: flex;
  gap: 6px;
  margin-bottom: 12px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--brand-text-regular);
}

.tip-icon {
  flex-shrink: 0;
  margin-top: 2px;
  color: var(--brand-warning);
}

.tip-text {
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/* 卡片元信息 */
.card-meta {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: auto;
  padding-top: 12px;
  border-top: 1px solid var(--brand-border-color-lighter);
  font-size: 12px;
  color: var(--brand-text-sub);
}

.meta-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.meta-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
}

/* 详情弹窗 */
.detail-type-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  border-radius: var(--brand-radius-sm);
  font-size: 12px;
  font-weight: 500;
}

.detail-head h3 {
  margin: 8px 0 0;
  font-size: 18px;
  color: #303133;
}

.detail-section {
  margin-bottom: 16px;
}

/* 话术拆解：命中可疑话术的汇总与正文标记 */
.risk-panel {
  margin-bottom: 18px;
  padding: 12px 14px;
  border: 1px solid #fde2e2;
  background: #fef7f7;
  border-radius: var(--brand-radius);
}

.risk-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-danger);
}

.risk-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.risk-tag {
  padding: 2px 8px;
  font-size: 12px;
  line-height: 18px;
  color: #c45656;
  background: #fdecec;
  border-radius: 4px;
}

.detail-text :deep(.risk-mark) {
  padding: 0 2px;
  color: #c45656;
  background: #ffecec;
  border-bottom: 1px dashed #f56c6c;
  border-radius: 2px;
}

.detail-section h4 {
  margin: 0 0 8px;
  font-size: 14px;
  color: #303133;
  font-weight: 600;
}

.detail-text {
  margin: 0;
  line-height: 1.7;
  color: #606266;
  font-size: 13px;
  white-space: pre-wrap;
}

.tips-box {
  background: #ecf5ff;
  border-left: 3px solid #409eff;
  padding: 12px 14px;
  border-radius: 4px;
}

.tips-box h4 {
  color: #409eff;
}

@media (max-width: 768px) {
  .cases-grid {
    grid-template-columns: 1fr;
  }
}

.cases-pagination {
  grid-column: 1 / -1;
  display: flex;
  justify-content: center;
  padding: 4px 0 8px;
}
</style>
