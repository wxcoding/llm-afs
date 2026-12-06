<template>
  <div class="knowledge-page">
    <PageHeader
      title="知识库"
      description="防骗知识条目管理，支持分类、标签与语义检索"
    />

    <FilterBar>
      <template #left>
        <el-radio-group v-model="searchMode" size="default" @change="handleSearchModeChange">
          <el-radio-button value="keyword">关键词</el-radio-button>
          <el-radio-button value="semantic">语义</el-radio-button>
        </el-radio-group>
        <el-input
          v-model="searchKeyword"
          :placeholder="searchMode === 'semantic' ? '输入语义检索内容...' : '搜索知识...'"
          clearable
          style="width: 250px"
          @keyup.enter="handleSearch"
        >
          <template #append>
            <el-button @click="handleSearch">搜索</el-button>
          </template>
        </el-input>
        <el-select
          v-model="selectedCategory"
          :disabled="searchMode === 'semantic'"
          placeholder="选择分类"
          style="width: 150px"
          @change="loadKnowledge"
        >
          <el-option label="全部分类" value="" />
          <el-option
            v-for="option in categoryOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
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
        <el-button type="primary" :icon="Plus" @click="showAddDialog">新增知识</el-button>
        <el-button v-if="isAdmin" type="primary" plain :icon="Upload" @click="showUploadDialog">上传文档</el-button>
      </template>
    </FilterBar>

    <!-- 向量化状态统计面板 -->
    <VectorStatBar
      :visible="isAdmin"
      :stat-items="statItems"
      :vector-stats="vectorStats"
    />

    <el-card shadow="never" class="table-card">
      <template v-if="searchMode === 'semantic'">
        <SemanticResultList v-if="semanticResults.length > 0" :results="semanticResults" />
        <el-empty v-else-if="semanticSearched" description="未找到相关内容" />
        <el-empty v-else description="输入内容后点击搜索，基于语义检索知识库" />
      </template>

      <template v-else>
        <ContentSkeleton v-if="loading && pageData.list.length === 0" variant="list" :count="5" />
        <template v-else>
          <div class="knowledge-list">
            <KnowledgeItem
              v-for="k in pageData.list"
              :key="k.id"
              :item="k"
              :expanded="expandedIds.includes(k.id)"
              :status-text="getStatusText(k.status)"
              @toggle="toggleExpand(k.id)"
              @edit="showEditDialog"
              @delete="handleDelete"
            />
          </div>

          <div v-if="pageData.total > pageSize" class="knowledge-pagination">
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

          <EmptyState v-if="pageData.list.length === 0" description="暂无知识内容">
            <el-button v-if="isAdmin" type="primary" :icon="Upload" @click="showUploadDialog">上传文档</el-button>
          </EmptyState>
        </template>
      </template>
    </el-card>

    <KnowledgeFormDialog
      v-model:visible="dialogVisible"
      :is-admin="isAdmin"
      :is-edit="isEdit"
      :form="form"
      :submitting="submitting"
      :category-options="categoryOptions"
      @submit="handleSubmit"
      @submit-audit="handleSubmitAudit"
    />

    <KnowledgeUploadDialog
      v-model:visible="uploadDialogVisible"
      :uploading="uploading"
      :default-category="uploadForm.category"
      :file-list="fileList"
      :category-options="categoryOptions"
      @upload="handleUpload"
      @file-change="handleFileChange"
      @file-remove="handleFileRemove"
    />
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Upload } from '@element-plus/icons-vue'
import {
  getAllKnowledge,
  getKnowledgePage,
  semanticSearch,
  addKnowledge,
  updateKnowledge,
  deleteKnowledge,
  uploadDocument,
  submitForAudit,
  getVectorStatusStats
} from '@/api/knowledge'
import dict from '@/utils/dict'
import { isVectorStatusInProgress } from '@/utils/vectorStatus'
import { useUserStore } from '@/stores/user'
import FilterBar from '@/components/common/FilterBar.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import KnowledgeItem from '@/components/business/KnowledgeItem.vue'
import KnowledgeFormDialog from '@/components/business/KnowledgeFormDialog.vue'
import KnowledgeUploadDialog from '@/components/business/KnowledgeUploadDialog.vue'
import SemanticResultList from '@/components/business/SemanticResultList.vue'
import ContentSkeleton from '@/components/common/ContentSkeleton.vue'
import VectorStatBar from '@/components/business/VectorStatBar.vue'
import { useSemanticSearch } from '@/composables/useSemanticSearch'
import { useVectorStatusPolling } from '@/composables/useVectorStatusPolling'

const loading = ref(false)
const expandedIds = ref([])
const selectedCategory = ref('')
const dialogVisible = ref(false)
const uploadDialogVisible = ref(false)
const isEdit = ref(false)
const submitting = ref(false)
const uploading = ref(false)
const fileList = ref([])
const form = ref({ id: null, title: '', category: '', content: '' })
const uploadForm = ref({ category: '' })
const userStore = useUserStore()
const isAdmin = computed(() => userStore.isAdmin)

// 服务端分页
const currentPage = ref(1)
const pageSize = ref(10)
const pageData = ref({ list: [], total: 0 })

// URL 持久化：mounted 前 restoreFromUrl 会改 ref，watch 需跳过
const initializing = ref(true)

const route = useRoute()
const router = useRouter()

// 将分页、筛选条件同步到 URL query（replace 模式，避免历史栈膨胀）
// 保留已有的问答来源跳转参数 id 不清除
const syncUrl = () => {
  const q = {
    ...(route.query.id ? { id: route.query.id } : {}),
    pageNum: String(currentPage.value),
    pageSize: String(pageSize.value)
  }
  if (searchKeyword.value?.trim()) q.keyword = searchKeyword.value.trim()
  if (selectedCategory.value) q.category = selectedCategory.value
  if (statusFilter.value) q.status = statusFilter.value
  if (searchMode.value) q.searchMode = searchMode.value

  // 只在 URL 变化时才 replace，避免无意义的 history push
  const cur = route.query
  const keys = Object.keys(q).concat(Object.keys(cur)).filter((v, i, a) => a.indexOf(v) === i)
  const changed = keys.some(k => String(cur[k] ?? '') !== String(q[k] ?? ''))
  if (!changed) return

  router.replace({ path: '/knowledge', query: q })
}

// 从 URL query 恢复分页 + 筛选，mounted 时先于 loadKnowledge 调用
const restoreFromUrl = () => {
  const q = route.query
  if (q.pageNum) currentPage.value = Math.max(1, Number(q.pageNum) || 1)
  if (q.pageSize) pageSize.value = Math.max(1, Math.min(100, Number(q.pageSize) || 10))
  if (q.keyword && typeof searchKeyword.value !== 'undefined') searchKeyword.value = String(q.keyword)
  if (q.category) selectedCategory.value = String(q.category)
  if (q.status) statusFilter.value = String(q.status)
  if (q.searchMode && typeof searchMode.value !== 'undefined') searchMode.value = String(q.searchMode)
}

// 从问答来源卡片跳转进来时，展开并定位到对应知识条目
const openKnowledgeFromQuery = async () => {
  const id = Number(route.query.id)
  if (!id) return
  if (!expandedIds.value.includes(id)) expandedIds.value.push(id)
  await nextTick()
  const el = document.querySelector(`[data-knowledge-id="${id}"]`)
  if (el) {
    el.scrollIntoView({ behavior: 'smooth', block: 'center' })
    el.classList.add('is-flash')
    setTimeout(() => el.classList.remove('is-flash'), 2000)
  }
  router.replace({ path: '/knowledge' })
}

const categoryOptions = ref([])

const vectorStats = ref({})

const statItems = [
  { key: 'PENDING', label: '待向量化', tagType: 'info' },
  { key: 'PROCESSING', label: '向量化中', tagType: 'warning' },
  { key: 'SUCCESS', label: '已索引', tagType: 'success' },
  { key: 'FAILED', label: '索引失败', tagType: 'danger' }
]

const loadVectorStats = async () => {
  try {
    const res = await getVectorStatusStats()
    if (res.success) {
      vectorStats.value = res.data || {}
    }
  } catch (e) {
    console.error('加载知识库向量化统计失败', e)
  }
}

const initDicts = async () => {
  await dict.getBatchDict(['knowledge_category', 'knowledge_status'])
  categoryOptions.value = dict.getDictOptions('knowledge_category')
}

const loadKnowledge = async () => {
  // 语义模式不走服务端分页，保持原有 getAllKnowledge 兼容
  if (searchMode.value === 'semantic') {
    loading.value = true
    try {
      const res = await getAllKnowledge()
      if (res.success) {
        pageData.value = { list: res.data || [], total: (res.data || []).length }
        // 只在有向量化中的条目时才启动轮询
        if (isInProgress.value) vectorPolling.start()
      }
    } finally {
      loading.value = false
      loadVectorStats()
    }
    return
  }

  // 关键词模式：走服务端分页接口
  loading.value = true
  try {
    const params = {
      pageNum: currentPage.value,
      pageSize: pageSize.value
    }
    if (searchKeyword.value?.trim()) params.keyword = searchKeyword.value.trim()
    if (selectedCategory.value) params.category = selectedCategory.value
    if (statusFilter.value) params.status = statusFilter.value

    const res = await getKnowledgePage(params)
    if (res.success) {
      pageData.value = res.data || { list: [], total: 0 }
      // 只在有向量化中的条目时才启动轮询
      if (isInProgress.value) vectorPolling.start()
    }
  } finally {
    loading.value = false
    loadVectorStats()
  }
}

// 翻页 → 保持筛选条件，加载对应页
const handlePageChange = (page) => {
  currentPage.value = page
  loadKnowledge()
  syncUrl()
}

// 新增/编辑/删除后刷新当前页；若当前页空了则回退一页
const refreshAfterMutation = async () => {
  await loadKnowledge()
  if (pageData.value.list.length === 0 && currentPage.value > 1) {
    currentPage.value--
    await loadKnowledge()
  }
}

// 向量化轮询：当前页存在待处理/处理中的记录时才启动，每 3 秒静默刷新
const vectorPolling = useVectorStatusPolling({
  mode: 'knowledge',
  loadList: loadKnowledge,
  loadVectorStats,
  isInProgress: computed(() =>
    pageData.value.list.some(k => k.status === 'ACTIVE' && isVectorStatusInProgress(k.vectorStatus))
  )
})

// 状态筛选：业务状态与索引状态分组展示，值域互不重叠
const statusFilter = ref('')
const statusGroups = [
  {
    label: '业务状态',
    options: [
      { label: '已发布', value: 'ACTIVE' },
      { label: '待审核', value: 'PENDING_REVIEW' },
      { label: '已拒绝', value: 'REJECTED' }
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

// 语义检索（composable）
const {
  searchMode,
  searchKeyword,
  semanticResults,
  semanticSearched,
  handleSearch,
  handleSearchModeChange
} = useSemanticSearch({
  fetcher: (kw) => semanticSearch(kw, 10, 'knowledge'),
  onKeywordSwitch: loadKnowledge
})

// 筛选条件变化 → 回第一页重新加载
// 注意：必须在 useSemanticSearch 解构之后，否则 TDZ 导致 ReferenceError
watch([searchKeyword, selectedCategory, statusFilter, searchMode], () => {
  // restoreFromUrl 会改这些 ref，initializing 期间跳过，mounted 末尾手动 load + sync
  if (initializing.value) return
  currentPage.value = 1
  loadKnowledge()
  syncUrl()
})

const toggleExpand = (id) => {
  const idx = expandedIds.value.indexOf(id)
  if (idx > -1) {
    expandedIds.value.splice(idx, 1)
  } else {
    expandedIds.value.push(id)
  }
}

const showAddDialog = () => {
  isEdit.value = false
  form.value = { id: null, title: '', category: '', content: '' }
  dialogVisible.value = true
}

const showEditDialog = (k) => {
  isEdit.value = true
  form.value = { id: k.id, title: k.title, category: k.category, content: k.content }
  dialogVisible.value = true
}

const handleSubmit = async (payload) => {
  if (!payload.title || !payload.category || !payload.content) {
    ElMessage.warning('请填写完整信息')
    return
  }
  submitting.value = true
  try {
    if (!isAdmin.value) {
      await submitForAudit({
        knowledgeId: isEdit.value ? payload.id : null,
        title: payload.title,
        content: payload.content,
        category: payload.category
      })
      ElMessage.success('已提交审核，等待管理员审批')
    } else {
      if (isEdit.value) {
        await updateKnowledge(payload.id, payload)
        ElMessage.success('更新成功')
      } else {
        await addKnowledge(payload)
        ElMessage.success('添加成功')
      }
    }
    dialogVisible.value = false
    await refreshAfterMutation()
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

// 管理员新增时也可主动走审核：不直接发布，交给"知识审核"页处理
const handleSubmitAudit = async (payload) => {
  if (!payload.title || !payload.category || !payload.content) {
    ElMessage.warning('请填写完整信息')
    return
  }
  submitting.value = true
  try {
    await submitForAudit({
      knowledgeId: null,
      title: payload.title,
      content: payload.content,
      category: payload.category
    })
    ElMessage.success('已提交审核，等待管理员审批')
    dialogVisible.value = false
    await refreshAfterMutation()
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

const handleDelete = async (id) => {
  try {
    await ElMessageBox.confirm('确定要删除该知识吗？删除后将同时从向量库中移除。', '提示', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning'
    })
    await deleteKnowledge(id)
    ElMessage.success('删除成功')
    await refreshAfterMutation()
  } catch (e) {
    if (e !== 'cancel') {
      // 拦截器已统一提示错误
    }
  }
}

const showUploadDialog = () => {
  fileList.value = []
  uploadForm.value.category = ''
  uploadDialogVisible.value = true
}

const handleFileChange = (file, files) => {
  fileList.value = files
}

const handleFileRemove = (file, files) => {
  fileList.value = files
}

const handleUpload = async (category) => {
  if (fileList.value.length === 0) {
    ElMessage.warning('请选择要上传的文件')
    return
  }

  uploading.value = true
  let successCount = 0
  let failCount = 0

  try {
    for (const fileItem of fileList.value) {
      try {
        await uploadDocument(fileItem.raw, category)
        successCount++
      } catch (e) {
        failCount++
      }
    }

    let msg = `上传完成：成功 ${successCount} 个`
    if (failCount > 0) {
      msg += `，失败 ${failCount} 个`
    }
    ElMessage.success(msg)

    if (successCount > 0) {
      uploadDialogVisible.value = false
      fileList.value = []
      await refreshAfterMutation()
    }
  } finally {
    uploading.value = false
  }
}

const getStatusText = (status) => {
  return dict.getDictName('knowledge_status', status) || '已发布'
}

onMounted(async () => {
  initDicts()
  // 先从 URL 恢复分页 + 筛选，再加载；initializing 期间 watch 跳过
  restoreFromUrl()
  initializing.value = false
  loadVectorStats()
  try {
    await loadKnowledge()
  } catch (e) {
    // 拦截器已统一提示错误
  }
  syncUrl()
  openKnowledgeFromQuery()
})
</script>

<style scoped>
.knowledge-page {
  padding: 0;
}

.table-card {
  margin-bottom: 16px;
  background: transparent !important;
  border: none !important;
  box-shadow: none !important;
}

.table-card :deep(.el-card__body) {
  padding: 0;
}

.knowledge-list {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.knowledge-pagination {
  display: flex;
  justify-content: center;
  padding: 12px 0 4px;
}
</style>
