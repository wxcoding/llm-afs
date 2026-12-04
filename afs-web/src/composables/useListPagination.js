import { ref, watch, computed } from 'vue'

/**
 * 通用前端分页：基于已过滤的本地列表切片渲染当前页。
 *
 * @param {import('vue').Ref<any[]>} filteredList 已过滤的源列表（响应式 ref）
 * @param {Object} [options]
 * @param {number} [options.pageSize=6] 每页条数；knowledge/cases 两页均为 6
 * @returns {{
 *   currentPage: import('vue').Ref<number>,
 *   pageSize: import('vue').Ref<number>,
 *   pagedList: import('vue').ComputedRef<any[]>
 * }}
 */
export function useListPagination(filteredList, options = {}) {
  const pageSize = ref(options.pageSize ?? 6)
  const currentPage = ref(1)

  // 过滤条件变化后重置到首页，避免"切换筛选后显示的是空页"
  watch(filteredList, () => {
    currentPage.value = 1
  })

  const pagedList = computed(() => {
    const start = (currentPage.value - 1) * pageSize.value
    return filteredList.value.slice(start, start + pageSize.value)
  })

  return { currentPage, pageSize, pagedList }
}
