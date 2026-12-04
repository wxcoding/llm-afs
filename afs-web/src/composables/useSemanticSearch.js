import { ref } from 'vue'
import { ElMessage } from 'element-plus'

/**
 * 通用语义检索流程：searchMode 切换、输入校验、doSemanticSearch、handleSearchModeChange。
 *
 * knowledge 页与 cases 页的语义检索流程结构完全相同：
 *  - searchMode: 'keyword' | 'semantic'
 *  - semanticResults: 检索结果列表
 *  - semanticSearched: 是否已执行过语义搜索（控制空态文案）
 *  - doSemanticSearch(keyword): 调后端接口
 *  - handleSearchModeChange(): 切回 keyword 时重置语义状态 + 重新加载列表
 *
 * 差异点封装在 fetcher：
 *  - knowledge: fetcher(kw) => semanticSearch(kw, 10, 'knowledge')
 *  - cases:     fetcher(kw) => semanticSearch(kw, 10, 'scamcase', selectedType || undefined)
 *
 * @param {Object} params
 * @param {(keyword: string) => Promise<{ success: boolean, data?: any[] }>} params.fetcher
 *   执行语义检索的函数；返回结构必须是 { success, data }
 * @param {Function} [params.onKeywordSwitch]
 *   切回 keyword 模式时的回调（knowledge 调 loadKnowledge，cases 不需要额外刷新）
 */
export function useSemanticSearch({ fetcher, onKeywordSwitch }) {
  const searchMode = ref('keyword')
  const searchKeyword = ref('')
  const semanticResults = ref([])
  const semanticSearched = ref(false)

  const doSemanticSearch = async () => {
    if (!searchKeyword.value?.trim()) return
    try {
      const res = await fetcher(searchKeyword.value.trim())
      if (res.success) {
        semanticResults.value = res.data || []
        semanticSearched.value = true
      }
    } catch (e) {
      // 拦截器已统一提示错误
    }
  }

  const handleSearch = () => {
    if (searchMode.value === 'semantic') {
      if (!searchKeyword.value?.trim()) {
        ElMessage.warning('请输入检索内容')
        return
      }
      doSemanticSearch()
    } else {
      // keyword 模式：调用方自行决定（knowledge 调 loadKnowledge，cases 靠本地 computed 过滤）
      onKeywordSwitch?.()
    }
  }

  const handleSearchModeChange = () => {
    // 切模式时清空语义状态
    semanticResults.value = []
    semanticSearched.value = false
    if (searchMode.value === 'keyword') {
      onKeywordSwitch?.()
    }
  }

  // 暴露给调用方：cases 在 el-input 上绑了 @clear="handleSearchClear"
  const handleSearchClear = () => {
    if (searchMode.value === 'semantic') {
      semanticResults.value = []
      semanticSearched.value = false
    }
  }

  return {
    searchMode,
    searchKeyword,
    semanticResults,
    semanticSearched,
    doSemanticSearch,
    handleSearch,
    handleSearchModeChange,
    handleSearchClear
  }
}
