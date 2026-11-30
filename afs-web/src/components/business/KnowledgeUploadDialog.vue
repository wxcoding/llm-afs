<template>
  <el-dialog :model-value="visible" title="上传文档" width="600px" @update:model-value="$emit('update:visible', $event)">
    <el-upload
      class="upload-dragger"
      drag
      multiple
      :auto-upload="false"
      :limit="10"
      :file-list="fileList"
      accept=".pdf,.doc,.docx,.md,.markdown,.txt,.xls,.xlsx"
      :on-change="handleFileChange"
      :on-remove="handleFileRemove"
      :on-exceed="handleExceed"
    >
      <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
      <div class="el-upload__text">将文件拖到此处，或<em>点击选择</em></div>
      <template #tip>
        <div class="el-upload__tip">
          支持 PDF / Word / Markdown / Excel / TXT，单个文件不超过 10MB，一次最多 10 个
        </div>
      </template>
    </el-upload>

    <el-form label-width="80px" class="category-form">
      <el-form-item label="分类">
        <el-select v-model="draftCategory" placeholder="不选择则自动分类" clearable style="width: 100%">
          <el-option label="自动分类" value="" />
          <el-option
            v-for="option in categoryOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="$emit('update:visible', false)">取消</el-button>
      <el-button type="primary" :loading="uploading" @click="$emit('upload', draftCategory)">
        上传 {{ fileList.length > 0 ? `(${fileList.length}个文件)` : '' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'

const props = defineProps({
  visible: { type: Boolean, default: false },
  uploading: { type: Boolean, default: false },
  defaultCategory: { type: String, default: '' },
  fileList: { type: Array, default: () => [] },
  categoryOptions: { type: Array, default: () => [] }
})

const emit = defineEmits(['update:visible', 'upload', 'file-change', 'file-remove'])

// 本地草稿：打开对话框时重置分类选择，提交时 emit，避免直接修改 props
const draftCategory = ref(props.defaultCategory)

watch(() => props.visible, (val) => {
  if (val) {
    draftCategory.value = props.defaultCategory
  }
})

const handleFileChange = (file, files) => {
  emit('file-change', file, files)
}

const handleFileRemove = (file, files) => {
  emit('file-remove', file, files)
}

const handleExceed = () => {
  ElMessage.warning('一次最多上传 10 个文件')
}
</script>

<style scoped>
.upload-dragger {
  width: 100%;
}

.upload-dragger :deep(.el-upload-dragger) {
  padding: 28px 16px;
  border-radius: 8px;
}

.upload-dragger :deep(.el-icon--upload) {
  font-size: 48px;
  margin-bottom: 8px;
  color: var(--el-color-primary);
}

.category-form {
  margin-top: 16px;
}
</style>
