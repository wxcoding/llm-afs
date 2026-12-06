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
    <VectorStatBar
      :visible="isAdmin"
      :stat-items="statItems"
      :vector-stats="vectorStats"
    />

    <!-- 案例列表（关键词模式） -->
    <div v-if="searchMode === 'keyword'" class="cases-grid">
      <template v-if="pageData.list.length">
        <el-card
          v-for="c in pageData.list"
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
      <div v-if="pageData.total > pageSize" class="cases-pagination">
        <el-pagination
          :current-page="currentPage"
          :page-size="pageSize"
          :total="pageData.total"
          :page-count="Math.ceil(pageData.total / pageSize)"
          @current-change="handlePageChange"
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
import { ref, computed, watch, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Phone, Connection, ChatDotRound, TrendCharts, WarningFilled, Clock, Edit, Delete } from '@element-plus/icons-vue'
import { storeToRefs } from 'pinia'
import { getAllCases, getCasePage, addCase, updateCase, deleteCase, getVectorStatusStats, submitCaseAudit } from '@/api/cases'
import { semanticSearch } from '@/api/knowledge'
import { useUserStore } from '@/stores/user'
import FilterBar from '@/components/common/FilterBar.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import SemanticResultList from '@/components/business/SemanticResultList.vue'
import ContentSkeleton from '@/components/common/ContentSkeleton.vue'
import VectorStatBar from '@/components/business/VectorStatBar.vue'
import { getVectorStatusPresentation, getVectorDotColor } from '@/utils/vectorStatus'
import { getScamTypeColor } from '@/utils/scamTypes'
import { escapeHtml, highlightWith } from '@/utils/caseHighlight'
import { useSemanticSearch } from '@/composables/useSemanticSearch'
import { useVectorStatusPolling } from '@/composables/useVectorStatusPolling'

// 管理员可直接发布；普通用户新增走审核
const userStore = useUserStore()
const { isAdmin } = storeToRefs(userStore)

const route = useRoute()
const router = useRouter()

// 从问答来源卡片跳转进来时，自动打开对应案例详情
const openCaseFromQuery = () => {
  const id = Number(route.query.id)
  if (!id) return
  const target = pageData.value.list.find(c => c.id === id)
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
const vectorDotColor = getVectorDotColor

const formatDate = time => {
  if (!time) return ''
  const d = new Date(time)
  if (Number.isNaN(d.getTime())) return ''
  const pad = n => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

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

// 先转义再高亮，避免案例正文中的 HTML 被当作标签渲染
// escapeHtml 已抽到 @/utils/caseHighlight，保证单测可覆盖 XSS 护栏
const highlightRisk = text => highlightWith(text, RISK_PATTERN)

const detailContentHtml = computed(() => highlightRisk(currentCase.value?.content))

const riskHits = computed(() => {
  const text = currentCase.value?.content || ''
  return RISK_RULES.filter(rule => rule.keys.some(key => text.includes(key))).map(rule => rule.label)
})

const pageData = ref({ list: [], total: 0 })
const loading = ref(false)
const selectedType = ref('')
const detailVisible = ref(false)
const formVisible = ref(false)
const isEdit = ref(false)
const submitting = ref(false)
const currentCase = ref(null)
const vectorStats = ref({ pending: 0, processing: 0, success: 0, failed: 0 })

// 服务端分页
const currentPage = ref(1)
const pageSize = ref(10)

// URL 持久化：mounted 前 restoreFromUrl 会改 ref，watch 需跳过
const initializing = ref(true)

// 将分页、筛选条件同步到 URL query（replace 模式，避免历史栈膨胀）
// 保留已有的问答来源跳转参数 id 不清除
const syncUrl = () => {
  const q = {
    ...(route.query.id ? { id: route.query.id } : {}),
    pageNum: String(currentPage.value),
    pageSize: String(pageSize.value)
  }
  if (searchKeyword.value?.trim()) q.keyword = searchKeyword.value.trim()
  if (selectedType.value) q.type = selectedType.value
  if (statusFilter.value) q.status = statusFilter.value
  if (searchMode.value) q.searchMode = searchMode.value

  // 只在 URL 变化时才 replace，避免无意义的 history push
  const cur = route.query
  const keys = Object.keys(q).concat(Object.keys(cur)).filter((v, i, a) => a.indexOf(v) === i)
  const changed = keys.some(k => String(cur[k] ?? '') !== String(q[k] ?? ''))
  if (!changed) return

  router.replace({ path: '/cases', query: q })
}

// 从 URL query 恢复分页 + 筛选，mounted 时先于 loadCases 调用
const restoreFromUrl = () => {
  const q = route.query
  if (q.pageNum) currentPage.value = Math.max(1, Number(q.pageNum) || 1)
  if (q.pageSize) pageSize.value = Math.max(1, Math.min(100, Number(q.pageSize) || 10))
  if (q.keyword && typeof searchKeyword.value !== 'undefined') searchKeyword.value = String(q.keyword)
  if (q.type) selectedType.value = String(q.type)
  if (q.status) statusFilter.value = String(q.status)
  if (q.searchMode && typeof searchMode.value !== 'undefined') searchMode.value = String(q.searchMode)
}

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

// 语义检索（composable）——cases 不绑定 onKeywordSwitch（关键词模式靠本地 computed 自动过滤）
// 注意：必须在 filteredCases 前声明，否则 filteredCases computed 内引用 searchKeyword 会报 TDZ
const {
  searchMode,
  searchKeyword,
  semanticResults,
  semanticSearched,
  handleSearch,
  handleSearchModeChange,
  handleSearchClear
} = useSemanticSearch({
  fetcher: (kw) => semanticSearch(kw, 10, 'scamcase', selectedType.value || undefined)
})

// 筛选条件变化 → 回第一页重新加载
watch([searchKeyword, selectedType, statusFilter, searchMode], () => {
  // restoreFromUrl 会改这些 ref，initializing 期间跳过，mounted 末尾手动 load + sync
  if (initializing.value) return
  currentPage.value = 1
  loadCases()
  syncUrl()
})

// 翻页 → 保持筛选条件，加载对应页
const handlePageChange = (page) => {
  currentPage.value = page
  loadCases()
  syncUrl()
}

// 新增/编辑/删除后刷新当前页；若当前页空了则回退一页
const refreshAfterMutation = async () => {
  await loadCases()
  if (pageData.value.list.length === 0 && currentPage.value > 1) {
    currentPage.value--
    await loadCases()
  }
}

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

const vectorPolling = useVectorStatusPolling({
  mode: 'cases',
  loadVectorStats,
  isInProgress: vectorStats // cases 直接传 ref 对象，轮询内部看 pending+processing
})

const selectType = (type) => {
  selectedType.value = type
  // 切换类型时清空语义结果，重新走关键词全量加载
  semanticResults.value = []
  semanticSearched.value = false
  currentPage.value = 1
  loadCases()
}

const loadCases = async () => {
  loading.value = true
  try {
    // 语义模式不走服务端分页，保持原有 getAllCases 兼容
    if (searchMode.value === 'semantic') {
      const res = await getAllCases()
      if (res.success) {
        pageData.value = { list: res.data || [], total: (res.data || []).length }
        if (isInProgress()) vectorPolling.start()
        loadVectorStats()
      }
    } else {
      // 关键词模式：走服务端分页接口
      const params = {
        pageNum: currentPage.value,
        pageSize: pageSize.value
      }
      if (selectedType.value) params.type = selectedType.value
      if (statusFilter.value) params.status = statusFilter.value
      if (searchKeyword.value?.trim()) params.keyword = searchKeyword.value.trim()

      const res = await getCasePage(params)
      if (res.success) {
        pageData.value = res.data || { list: [], total: 0 }
        if (isInProgress()) vectorPolling.start()
        loadVectorStats()
      }
    }
  } finally {
    loading.value = false
  }
}

// 统一判断 cases 模式下是否有待处理项（vectorStats ref 里看 pending+processing）
const isInProgress = () => {
  const s = vectorStats.value
  return (s?.pending ?? 0) > 0 || (s?.processing ?? 0) > 0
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
  await refreshAfterMutation()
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
      await refreshAfterMutation()
    } else {
      await addCase(form.value)
      ElMessage.success('添加成功')
      formVisible.value = false
      await refreshAfterMutation()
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
    await refreshAfterMutation()
  } catch (e) {
    if (e !== 'cancel') {
      // 拦截器已统一提示错误
    }
  }
}

onMounted(async () => {
  // 先从 URL 恢复分页 + 筛选，再加载；initializing 期间 watch 跳过
  restoreFromUrl()
  initializing.value = false
  try {
    await loadCases()
  } catch (e) {
    // 拦截器已统一提示错误
  }
  syncUrl()
  openCaseFromQuery()
  loadVectorStats()
  if (isInProgress()) vectorPolling.start()
})
</script>

<style scoped>
@import './cases-style.css';
</style>
