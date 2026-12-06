import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as knowledgeApi from '@/api/knowledge'
import KnowledgeIndex from './index.vue'

vi.mock('@/api/knowledge', () => ({
  getAllKnowledge: vi.fn(),
  getKnowledgePage: vi.fn(),
  semanticSearch: vi.fn(),
  addKnowledge: vi.fn(),
  updateKnowledge: vi.fn(),
  deleteKnowledge: vi.fn(),
  uploadDocument: vi.fn(),
  submitForAudit: vi.fn(),
  getVectorStatusStats: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ query: {} }),
  useRouter: () => ({ replace: vi.fn(), push: vi.fn() })
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => ({ isAdmin: true, userId: 1 })
}))

vi.mock('@/utils/dict', () => ({
  default: {
    getBatchDict: vi.fn(async () => {}),
    getDictOptions: () => [],
    getDictName: () => ''
  }
}))

describe('KnowledgeIndex 向量统计加载', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    knowledgeApi.getKnowledgePage.mockResolvedValue({
      success: true,
      data: {
        list: [{ id: 1, title: '测试知识', category: '诈骗类型', status: 'ACTIVE', vectorStatus: 'SUCCESS' }],
        total: 1
      }
    })
    knowledgeApi.getAllKnowledge.mockResolvedValue({ success: true, data: [] })
    knowledgeApi.getVectorStatusStats.mockResolvedValue({
      success: true,
      data: { SUCCESS: 15 }
    })
  })

  it('列表加载后会调用向量统计接口', async () => {
    mount(KnowledgeIndex, {
      global: {
        plugins: [createPinia()],
        stubs: {
          FilterBar: true,
          PageHeader: true,
          EmptyState: true,
          KnowledgeItem: true,
          KnowledgeFormDialog: true,
          KnowledgeUploadDialog: true,
          SemanticResultList: true,
          ContentSkeleton: true,
          VectorStatBar: true
        }
      }
    })

    await flushPromises()

    expect(knowledgeApi.getKnowledgePage).toHaveBeenCalled()
    expect(knowledgeApi.getVectorStatusStats).toHaveBeenCalled()
  })
})
