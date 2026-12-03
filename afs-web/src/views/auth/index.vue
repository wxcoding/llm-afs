<template>
  <div class="login-page">
    <div class="login-container">
      <div class="login-left">
        <ShieldIcon :size="360" class="brand-watermark" />
        <div class="brand-content">
          <div class="brand-logo">
            <ShieldIcon :size="22" />
            <span>智能反诈系统</span>
          </div>
          <h1 class="brand-title">让每一次对话<br />先过一次反诈判断</h1>
          <p class="brand-desc">结合真实案例与知识库，识别可疑话术、说明判断依据、给出应对建议。</p>
          <div class="feature-list">
            <div class="feature-item">
              <div class="feature-icon-box">
                <el-icon class="feature-icon"><Search /></el-icon>
              </div>
              <div class="feature-text">
                <div class="feature-title">智能问答</div>
                <div class="feature-desc">7×24 小时在线答疑</div>
              </div>
            </div>
            <div class="feature-item">
              <div class="feature-icon-box">
                <el-icon class="feature-icon"><Reading /></el-icon>
              </div>
              <div class="feature-text">
                <div class="feature-title">案例分析</div>
                <div class="feature-desc">真实案例深度解析</div>
              </div>
            </div>
            <div class="feature-item">
              <div class="feature-icon-box">
                <el-icon class="feature-icon"><InfoFilled /></el-icon>
              </div>
              <div class="feature-text">
                <div class="feature-title">知识库</div>
                <div class="feature-desc">全面防诈知识储备</div>
              </div>
            </div>
          </div>
        </div>
      </div>
      <div class="login-right">
        <div class="login-box">
          <div class="login-header">
            <div class="login-badge">
              <span class="badge-dot"></span>
              <span class="badge-text">{{ isRegister ? '注册新账号' : '安全登录' }}</span>
            </div>
            <h2>{{ isRegister ? '加入我们' : '欢迎回来' }}</h2>
            <p>{{ isRegister ? '创建您的专属账号，开启智能防诈之旅' : '登录您的账号，继续守护财产安全' }}</p>
          </div>
          <el-form :model="form" class="login-form" @submit.prevent="handleSubmit">
            <div class="form-item-wrapper">
              <div class="input-wrapper">
                <div class="input-prefix"><el-icon><User /></el-icon></div>
                <el-input
                  v-model="form.username"
                  :placeholder="isRegister ? '用户名（3-20位字母、数字、下划线）' : '请输入用户名'"
                  size="large"
                  class="custom-input"
                />
              </div>
            </div>
            <div class="form-item-wrapper">
              <div class="input-wrapper">
                <div class="input-prefix"><el-icon><Lock /></el-icon></div>
                <el-input
                  v-model="form.password"
                  type="password"
                  :placeholder="isRegister ? '密码（6-20位）' : '请输入密码'"
                  show-password
                  size="large"
                  class="custom-input"
                />
              </div>
            </div>
            <div class="form-item-wrapper">
              <el-button
                type="primary"
                class="login-btn"
                :loading="loading"
                size="large"
                @click="handleSubmit"
              >
                <span class="btn-text">{{ isRegister ? '立即注册' : '立即登录' }}</span>
                <span class="btn-arrow">→</span>
              </el-button>
            </div>
          </el-form>
          <div class="switch-mode">
            <div class="switch-divider">
              <span class="divider-text">或者</span>
            </div>
            <span class="switch-label">{{ isRegister ? '已有账号？' : '还没有账号？' }}</span>
            <el-button type="primary" text class="switch-btn" @click="switchMode">
              {{ isRegister ? '立即登录' : '立即注册' }}
            </el-button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Search, Reading, InfoFilled, User, Lock } from '@element-plus/icons-vue'
import { login, register } from '@/api/user'
import { useUserStore } from '@/stores/user'
import ShieldIcon from '@/components/common/ShieldIcon.vue'

const router = useRouter()
const userStore = useUserStore()
const isRegister = ref(false)
const loading = ref(false)
const formRef = ref(null)
const form = ref({
  username: '',
  password: ''
})

const switchMode = () => {
  isRegister.value = !isRegister.value
  if (isRegister.value) {
    form.value.username = ''
    form.value.password = ''
    if (formRef.value) {
      formRef.value.clearValidate()
    }
  }
}

const handleSubmit = async () => {
  if (!form.value.username || !form.value.password) {
    ElMessage.warning('请填写用户名和密码')
    return
  }

  if (isRegister.value) {
    if (form.value.username.length < 3 || form.value.username.length > 20) {
      ElMessage.warning('用户名长度应为3-20位')
      return
    }
    if (!/^[a-zA-Z0-9_]+$/.test(form.value.username)) {
      ElMessage.warning('用户名只能包含字母、数字、下划线')
      return
    }
    if (form.value.password.length < 6 || form.value.password.length > 20) {
      ElMessage.warning('密码长度应为6-20位')
      return
    }
  }

  loading.value = true
  try {
    const res = isRegister.value
      ? await register(form.value)
      : await login(form.value)

    if (res.success) {
      ElMessage.success(isRegister.value ? '注册成功' : '登录成功')
      userStore.setUser(res.data.user)
      userStore.setToken(res.data.token)
      router.push('/chat')
    }
  } catch (e) {
    // 拦截器已统一提示错误
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  height: 100vh;
  background: var(--brand-bg-page);
}

.login-container {
  display: flex;
  height: 100vh;
}

/* 左侧品牌区：与首页 hero 同源 */
.login-left {
  position: relative;
  flex: 1;
  display: flex;
  align-items: center;
  padding: 48px 8%;
  background: var(--brand-sidebar-bg);
  overflow: hidden;
}

.brand-watermark {
  position: absolute;
  right: -70px;
  bottom: -90px;
  color: #ffffff;
  opacity: 0.04;
  pointer-events: none;
}

.brand-content {
  position: relative;
  z-index: 1;
  max-width: 440px;
  color: #ffffff;
}

.brand-logo {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 56px;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.5px;
  color: rgba(255, 255, 255, 0.9);
}

.brand-title {
  margin: 0 0 16px;
  font-size: 34px;
  font-weight: 600;
  line-height: 1.45;
  letter-spacing: 0.2px;
  color: #ffffff;
}

.brand-desc {
  margin: 0 0 48px;
  font-size: 14px;
  line-height: 1.8;
  color: rgba(255, 255, 255, 0.62);
}

.feature-list {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.feature-item {
  display: flex;
  align-items: center;
  gap: 14px;
}

.feature-icon-box {
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.08);
  color: #8cc5ff;
}

.feature-icon {
  font-size: 18px;
}

.feature-text {
  flex: 1;
}

.feature-title {
  font-size: 14px;
  font-weight: 500;
  color: rgba(255, 255, 255, 0.92);
}

.feature-desc {
  margin-top: 3px;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.5);
}

.login-right {
  width: 440px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px;
  background: var(--brand-bg-card);
  box-shadow: -1px 0 0 var(--brand-border-color-lighter);
  overflow-y: auto;
  scrollbar-width: none;
}

.login-right::-webkit-scrollbar {
  display: none;
}

.login-box {
  width: 100%;
  max-width: 360px;
}

.login-header {
  text-align: left;
  margin-bottom: 32px;
}

.login-badge {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 12px;
  background: var(--el-color-primary-light-9);
  border-radius: 999px;
  margin-bottom: 18px;
}

.badge-dot {
  width: 6px;
  height: 6px;
  background: var(--brand-primary);
  border-radius: 50%;
}

.badge-text {
  font-size: 12px;
  font-weight: 500;
  color: var(--brand-primary);
  letter-spacing: 0.3px;
}

.login-header h2 {
  margin: 0 0 8px;
  font-size: 26px;
  font-weight: 600;
  color: var(--brand-text-main);
  letter-spacing: 0.2px;
}

.login-header p {
  margin: 0;
  font-size: 13px;
  color: var(--brand-text-sub);
  line-height: 1.6;
}

.login-form {
  margin-bottom: 8px;
}

.form-item-wrapper {
  margin-bottom: 20px;
}

.form-item-wrapper:last-child {
  margin-bottom: 0;
}

.input-wrapper {
  position: relative;
}

.input-prefix {
  position: absolute;
  left: 14px;
  top: 50%;
  transform: translateY(-50%);
  font-size: 18px;
  color: var(--brand-text-placeholder);
  z-index: 10;
  display: flex;
}

.custom-input :deep(.el-input__wrapper) {
  padding: 10px 14px 10px 42px;
  border-radius: var(--brand-radius);
  background: var(--brand-bg-hover);
  border: 1px solid transparent;
  box-shadow: none;
  transition: all 0.2s ease;
}

.custom-input :deep(.el-input__wrapper:hover) {
  background: #ffffff;
  border-color: var(--brand-border-color);
}

.custom-input :deep(.el-input__wrapper.is-focus) {
  background: #ffffff;
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.12);
}

.login-btn {
  width: 100%;
  height: 46px;
  font-size: 15px;
  font-weight: 500;
  border-radius: var(--brand-radius);
  background: var(--brand-primary);
  border: none;
  transition: background 0.2s ease;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  box-shadow: none;
  margin: 0;
  padding: 0;
}

.login-btn:hover {
  background: var(--brand-primary-dark);
}

.btn-arrow {
  transition: transform 0.2s ease;
}

.login-btn:hover .btn-arrow {
  transform: translateX(4px);
}

.switch-mode {
  text-align: center;
  padding-top: 28px;
}

.switch-divider {
  display: flex;
  align-items: center;
  margin-bottom: 24px;
}

.switch-divider::before,
.switch-divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--brand-border-color-lighter);
}

.divider-text {
  padding: 0 20px;
  font-size: 13px;
  color: var(--brand-text-sub);
}

.switch-label {
  font-size: 14px;
  color: var(--brand-text-sub);
  margin-right: 6px;
}

.switch-btn {
  font-size: 14px;
  font-weight: 500;
  padding: 4px 8px;
  color: var(--brand-primary);
}

.switch-btn:hover {
  color: var(--brand-primary-dark);
  text-decoration: underline;
}

@media (max-width: 820px) {
  .login-left {
    display: none;
  }

  .login-right {
    width: 100%;
    box-shadow: none;
  }
}
</style>
