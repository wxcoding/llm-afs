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
    <div v-if="isAdmin" class="vector-stat-bar">
      <div v-for="item in statItems" :key="item.key" class="stat-item">
        <el-tag :type="item.tagType" size="small" effect="plain">{{ item.label }}</el-tag>
        <span class="stat-count">{{ vectorStats[item.key] || 0 }}</span>
      </div>
    </div>

    <el-card shadow="never" class="table-card">
      <template v-if="searchMode === 'semantic'">
        <SemanticResultList v-if="semanticResults.length > 0" :results="semanticResults" />
        <el-empty v-else-if="semanticSearched" description="未找到相关内容" />
        <el-empty v-else description="输入内容后点击搜索，基于语义检索知识库" />
      </template>

      <template v-else>
        <ContentSkeleton v-if="loading && knowledgeList.length === 0" variant="list" :count="5" />
        <template v-else>
          <div class="knowledge-list">
            <section v-for="group in groupedKnowledge" :key="group.name" class="know-group">
              <div class="group-head">
                <span class="group-name">{{ group.name }}</span>
                <span class="group-count">{{ group.items.length }}</span>
              </div>
              <KnowledgeItem
                v-for="k in group.items"
                :key="k.id"
                :item="k"
                :expanded="expandedIds.includes(k.id)"
                :status-text="getStatusText(k.status)"
                @toggle="toggleExpand(k.id)"
                @edit="showEditDialog"
                @delete="handleDelete"
              />
            </section>
          </div>

          <div v-if="filteredKnowledge.length > pageSize" class="knowledge-pagination">
            <el-pagination
              v-model:current-page="currentPage"
              :page-size="pageSize"
              :total="filteredKnowledge.length"
              layout="prev, pager, next"
              background
            />
          </div>

          <EmptyState v-if="filteredKnowledge.length === 0" description="暂无知识内容">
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
import { ref, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Upload } from '@element-plus/icons-vue'
import {
  getAllKnowledge,
  getKnowledgeByCategory,
  searchKnowledge,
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

const knowledgeList = ref([])
const loading = ref(false)
const expandedIds = ref([])
const selectedCategory = ref('')
const searchKeyword = ref('')
const searchMode = ref('keyword')
const semanticResults = ref([])
const semanticSearched = ref(false)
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

const route = useRoute()
const router = useRouter()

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
    // 拦截器已统一提示错误
  }
}

const initDicts = async () => {
  await dict.getBatchDict(['knowledge_category', 'knowledge_status'])
  categoryOptions.value = dict.getDictOptions('knowledge_category')
}

const loadKnowledge = async () => {
  loading.value = true
  try {
    let res
    if (searchKeyword.value && searchMode.value === 'keyword') {
      res = await searchKnowledge(searchKeyword.value)
    } else if (selectedCategory.value) {
      res = await getKnowledgeByCategory(selectedCategory.value)
    } else {
      res = await getAllKnowledge()
    }
    if (res.success) {
      knowledgeList.value = res.data || []
      scheduleVectorStatusPolling()
      loadVectorStats()
    }
  } finally {
    loading.value = false
  }
}

// 向量化状态轮询：列表中存在待处理/处理中的记录时，每 3 秒静默刷新，直至全部完成
let pollTimer = null
const scheduleVectorStatusPolling = () => {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  const hasInProgress = knowledgeList.value.some(k => k.status === 'ACTIVE' && isVectorStatusInProgress(k.vectorStatus))
  if (hasInProgress) {
    pollTimer = setTimeout(loadKnowledge, 3000)
  }
}

// 状态筛选：业务状态与索引状态分组展示，值域互不重叠
const statusFilter = ref('')
const statusGroups = [
  {
    label: '业务状态',
    options: [
      { label: '已发布', value: 'ACTIVE' },
      { label: '待审核', value: 'PENDING_REVIEW' },
      { label: '草稿', value: 'DRAFT' },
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

const filteredKnowledge = computed(() => {
  const status = statusFilter.value
  if (!status) return knowledgeList.value
  return knowledgeList.value.filter(k => k.status === status || k.vectorStatus === status)
})

// 前端分页：知识条目较多时仅渲染当前页，避免一次铺开全部内容
const currentPage = ref(1)
const pageSize = ref(6)
const pagedKnowledge = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  return filteredKnowledge.value.slice(start, start + pageSize.value)
})
watch([knowledgeList, statusFilter], () => {
  currentPage.value = 1
})

// 按分类分组展示：同类知识聚在一起，避免一长串平铺
const groupedKnowledge = computed(() => {
  const groups = new Map()
  pagedKnowledge.value.forEach(item => {
    const name = item.category || '未分类'
    if (!groups.has(name)) groups.set(name, [])
    groups.get(name).push(item)
  })
  return [...groups.entries()]
    .map(([name, items]) => ({ name, items }))
    .sort((a, b) => b.items.length - a.items.length)
})

const handleSearch = () => {
  if (searchMode.value === 'semantic') {
    if (!searchKeyword.value?.trim()) {
      ElMessage.warning('请输入检索内容')
      return
    }
    doSemanticSearch()
  } else {
    loadKnowledge()
  }
}

const doSemanticSearch = async () => {
  if (!searchKeyword.value?.trim()) return
  try {
    const res = await semanticSearch(searchKeyword.value, 10, 'knowledge')
    if (res.success) {
      semanticResults.value = res.data || []
      semanticSearched.value = true
    }
  } catch (e) {
    // 拦截器已统一提示错误
  }
}

const handleSearchModeChange = () => {
  semanticResults.value = []
  semanticSearched.value = false
  if (searchMode.value === 'keyword') {
    loadKnowledge()
  }
}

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
      const userId = userStore.userId
      await submitForAudit({
        knowledgeId: isEdit.value ? payload.id : null,
        title: payload.title,
        content: payload.content,
        category: payload.category,
        submitUserId: userId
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
    loadKnowledge()
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    submitting.value = false
  }
}

// 管理员新增时也可主动走审核：不直接发布，交给“知识审核”页处理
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
      category: payload.category,
      submitUserId: userStore.userId
    })
    ElMessage.success('已提交审核，等待管理员审批')
    dialogVisible.value = false
    loadKnowledge()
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
    loadKnowledge()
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
      loadKnowledge()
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
  try {
    await loadKnowledge()
  } catch (e) {
    // 拦截器已统一提示错误
  }
  openKnowledgeFromQuery()
})

onBeforeUnmount(() => {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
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

.knowledge-list {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.know-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding-left: 18px;
}

.group-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-text-main);
}

.group-count {
  padding: 0 7px;
  font-size: 12px;
  line-height: 18px;
  color: var(--brand-text-sub);
  background: var(--el-fill-color-light);
  border-radius: 999px;
}

.knowledge-pagination {
  display: flex;
  justify-content: center;
  padding: 12px 0 4px;
}
</style>
