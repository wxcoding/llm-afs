<template>
  <div v-loading="loading" class="config-page">
    <PageHeader
      title="模型配置"
      description="配置对话提示词与检索模型参数"
    />

    <el-card shadow="never">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="提示词配置" name="prompt">
          <el-form :model="promptConfig" label-width="120px">
            <el-form-item label="System Prompt">
              <el-input v-model="promptConfig.system_prompt" type="textarea" :rows="6" placeholder="设置AI助手的系统提示词" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="handleSavePrompt">保存</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <el-tab-pane label="模型配置" name="model">
          <el-alert
            type="info"
            :closable="false"
            show-icon
            title="实际生效的模型由服务端环境变量 AI_DASHSCOPE_MODEL 决定，修改后需重启服务；此处仅展示当前默认配置。"
          />
          <el-form label-width="120px" class="model-info">
            <el-form-item label="对话模型">
              <el-tag effect="plain">qwen4-max</el-tag>
            </el-form-item>
            <el-form-item label="向量模型">
              <el-tag effect="plain">text-embedding-v4</el-tag>
            </el-form-item>
            <el-form-item label="重排模型">
              <el-tag effect="plain">qwen3-rerank</el-tag>
            </el-form-item>
          </el-form>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { ElMessage } from 'element-plus'
import { getConfigsByType, updateConfig } from '@/api/config'
const activeTab = ref('prompt')
const promptConfig = ref({ system_prompt: '' })
const loading = ref(false)

const loadConfigs = async () => {
  loading.value = true
  try {
    const promptRes = await getConfigsByType('prompt')
    promptConfig.value = promptRes.data || { system_prompt: '' }
  } catch (error) {
    console.error('加载配置失败:', error)
  } finally {
    loading.value = false
  }
}

const handleSavePrompt = async () => {
  try {
    await updateConfig('system_prompt', promptConfig.value.system_prompt)
    ElMessage.success('保存成功')
  } catch (error) {
    // 拦截器已统一提示错误
  }
}

onMounted(() => {
  loadConfigs()
})
</script>

<style scoped>
.config-page {
  padding: 0;
}

.model-info {
  margin-top: 16px;
}
</style>
