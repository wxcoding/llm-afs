<template>
  <div v-loading="loading" class="cases-page">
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
      </template>
      <template #right>
        <el-button v-if="isAdmin" type="primary" :icon="Plus" @click="showAddDialog">新增案例</el-button>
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
          v-for="c in filteredCases"
          :key="c.id"
          shadow="hover"
          class="case-card"
          @click="showDetail(c)"
        >
          <div class="card-top">
            <div class="type-tag-group">
              <el-tag
                :color="typeMeta[c.type]?.color || '#f56c6c'"
                effect="dark"
                size="small"
                class="type-tag"
              >
                <el-icon v-if="typeMeta[c.type]?.icon"><component :is="typeMeta[c.type].icon" /></el-icon>
                {{ c.type }}
              </el-tag>
              <el-tag
                v-if="isAdmin && c.status && c.status !== 'ACTIVE'"
                :type="caseStatusPresentation(c.status).tagType"
                size="small"
                effect="plain"
              >
                {{ caseStatusPresentation(c.status).text }}
              </el-tag>
              <el-tag
                v-if="isAdmin && c.vectorStatus"
                :type="getVectorStatusPresentation(c.vectorStatus).tagType"
                size="small"
                effect="plain"
                class="vector-tag"
              >
                {{ getVectorStatusPresentation(c.vectorStatus).text }}
              </el-tag>
            </div>
            <span v-if="isAdmin" class="card-actions" @click.stop>
              <el-button link type="primary" size="small" :icon="Edit" @click="showEditDialog(c)">编辑</el-button>
              <el-button link type="danger" size="small" :icon="Delete" @click="handleDelete(c.id)">删除</el-button>
            </span>
          </div>
          <h3 class="card-title">{{ c.title }}</h3>
          <p class="card-content">{{ c.content }}</p>
          <div v-if="c.tips" class="card-tip">
            <span class="tip-label"><el-icon><InfoFilled /></el-icon>提示：</span>
            <span class="tip-text">{{ c.tips }}</span>
          </div>
        </el-card>
      </template>
      <el-card v-else shadow="never" class="empty-card">
        <el-empty :description="searchKeyword ? '当前类型下未找到匹配的案例' : '暂无案例，点击右上角新增'" :image-size="120" />
      </el-card>
    </div>

    <!-- 语义搜索结果 -->
    <div v-else>
      <SemanticResultList v-if="semanticResults.length > 0" :results="semanticResults" />
      <el-empty v-else-if="semanticSearched" description="未找到相关案例" />
      <el-empty v-else description="输入案情描述后点击搜索，基于语义检索案例库" />
    </div>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" width="640px">
      <template #header>
        <div v-if="currentCase" class="detail-head">
          <el-tag
            :color="typeMeta[currentCase.type]?.color || '#f56c6c'"
            effect="dark"
            size="small"
          >
            <el-icon v-if="typeMeta[currentCase.type]?.icon"><component :is="typeMeta[currentCase.type].icon" /></el-icon>
            {{ currentCase.type }}
          </el-tag>
          <h3>{{ currentCase.title }}</h3>
        </div>
      </template>
      <div v-if="currentCase" class="case-detail">
        <section class="detail-section">
          <h4>案例经过</h4>
          <p class="detail-text">{{ currentCase.content }}</p>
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
        <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Phone, Connection, ChatDotRound, TrendCharts, InfoFilled, Edit, Delete } from '@element-plus/icons-vue'
import { storeToRefs } from 'pinia'
import { getAllCases, getCasesByType, addCase, updateCase, deleteCase, getVectorStatusStats } from '@/api/cases'
import { semanticSearch } from '@/api/knowledge'
import { useUserStore } from '@/stores/user'
import FilterBar from '@/components/common/FilterBar.vue'
import SemanticResultList from '@/components/business/SemanticResultList.vue'
import { getVectorStatusPresentation } from '@/utils/vectorStatus'

// 仅管理员可见案例增删改操作
const { isAdmin } = storeToRefs(useUserStore())


// 类型元信息：统一驱动徽章配色与图标
const typeMeta = {
  电信诈骗: { color: '#f56c6c', icon: Phone },
  网络诈骗: { color: '#e6a23c', icon: Connection },
  情感诈骗: { color: '#06b6d4', icon: ChatDotRound },
  投资诈骗: { color: '#7c6cf5', icon: TrendCharts }
}

const caseStatusPresentation = status => {
  const map = {
    PENDING_REVIEW: { text: '待审核', tagType: 'warning' },
    REJECTED:       { text: '已拒绝', tagType: 'danger' },
    INACTIVE:       { text: '已下线', tagType: 'info' }
  }
  return map[status] || { text: status, tagType: 'info' }
}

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

// 关键词模式下在已加载案例内做本地过滤
const filteredCases = computed(() => {
  const kw = searchKeyword.value?.trim()
  if (!kw) return cases.value
  const lower = kw.toLowerCase()
  return cases.value.filter(c => {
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

const handleSubmit = async () => {
  if (!form.value.title || !form.value.type || !form.value.content) {
    ElMessage.warning('请填写完整信息')
    return
  }
  submitting.value = true
  try {
    if (isEdit.value) {
      await updateCase(form.value.id, form.value)
      ElMessage.success('更新成功')
    } else {
      await addCase(form.value)
      ElMessage.success('添加成功')
    }
    formVisible.value = false
    loadCases()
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

onMounted(() => {
  loadCases()
  loadVectorStats()
  // 向量化状态轮询：有待处理任务时每 3 秒刷新，全部完成后停止
  let pollTimer = setInterval(async () => {
    await loadVectorStats()
    const s = vectorStats.value
    if (s.pending === 0 && s.processing === 0) {
      clearInterval(pollTimer)
    }
  }, 3000)
  // 1 分钟兜底清除
  setTimeout(() => clearInterval(pollTimer), 60000)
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
  background: #fff;
  border-radius: 4px;
  box-shadow: 0 1px 4px rgba(0, 21, 41, 0.08);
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

/* 卡片网格 */
.cases-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(380px, 1fr));
  gap: 16px;
}

.case-card {
  cursor: pointer;
  display: flex;
  flex-direction: column;
  transition: box-shadow 0.2s;
}

.empty-card {
  grid-column: 1 / -1;
}

.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}

.card-top .type-tag-group {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.type-tag {
  border: none;
}

.vector-tag {
  flex-shrink: 0;
}

.card-actions {
  display: flex;
  gap: 4px;
}

.card-title {
  margin: 0 0 8px;
  font-size: 15px;
  font-weight: 600;
  color: #303133;
  line-height: 1.4;
}

.card-content {
  margin: 0 0 12px;
  color: #909399;
  font-size: 13px;
  line-height: 1.6;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  flex: 1;
}

.card-tip {
  background: #f4f4f5;
  border-radius: 4px;
  padding: 8px 10px;
  font-size: 12px;
  color: #606266;
  display: flex;
  gap: 4px;
}

.tip-label {
  flex-shrink: 0;
}

.tip-text {
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/* 详情弹窗 */
.detail-head h3 {
  margin: 8px 0 0;
  font-size: 18px;
  color: #303133;
}

.detail-section {
  margin-bottom: 16px;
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
</style>
