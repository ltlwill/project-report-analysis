<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { NButton, NCheckbox, NIcon, NInput } from 'naive-ui'
import { authApi } from '../api/auth'
import { setAuth } from '../api/token'
import { useFilterStore } from '../stores/filters'

const router = useRouter()
const route = useRoute()
const filtersStore = useFilterStore()

const REMEMBER_KEY = 'wh_login_remember'

interface RememberedLogin {
  empNo: string
  password: string
}

function readRemembered(): RememberedLogin | null {
  const raw = localStorage.getItem(REMEMBER_KEY)
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw) as Partial<RememberedLogin>
    if (typeof parsed.empNo === 'string' && typeof parsed.password === 'string') {
      return { empNo: parsed.empNo, password: parsed.password }
    }
    return null
  } catch {
    return null
  }
}

const remembered = readRemembered()
const empNo = ref(remembered?.empNo ?? '')
const password = ref(remembered?.password ?? '')
const remember = ref(!!remembered)
const pending = ref(false)
const error = ref('')
const envLabel = import.meta.env.VITE_ENV_LABEL

async function submit() {
  if (pending.value) return
  const account = empNo.value.trim()
  if (!account || !password.value) {
    error.value = '请输入账号和密码'
    return
  }
  pending.value = true
  error.value = ''
  try {
    const result = await authApi.login({ empNo: account, password: password.value })
    setAuth(result.token, { empNo: result.empNo, name: result.name })
    filtersStore.reset()
    if (remember.value) {
      localStorage.setItem(REMEMBER_KEY, JSON.stringify({ empNo: account, password: password.value }))
    } else {
      localStorage.removeItem(REMEMBER_KEY)
    }
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/'
    await router.replace(redirect.startsWith('/') ? redirect : '/')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '登录失败，请稍后重试'
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <section class="brand-panel">
      <div class="brand-glow brand-glow-a" aria-hidden="true"></div>
      <div class="brand-glow brand-glow-b" aria-hidden="true"></div>
      <div class="brand-content">
        <div class="brand-badge">
          <n-icon :size="24" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 3v18h18" />
              <rect x="7" y="11" width="3" height="6" rx="1" />
              <rect x="12" y="7" width="3" height="10" rx="1" />
              <rect x="17" y="13" width="3" height="4" rx="1" />
            </svg>
          </n-icon>
        </div>
        <h1>工时填报数据分析</h1>
        <p class="brand-desc">面向研发团队的工时填报监控平台<br />实时掌握缺填、错填与人员填报动态</p>
        <ul class="brand-points">
          <li><span class="dot" aria-hidden="true"></span>多维趋势 · 实时刷新</li>
          <li><span class="dot" aria-hidden="true"></span>缺填 / 错填 · 明细下钻</li>
          <li><span class="dot" aria-hidden="true"></span>人员数据 · 一键导出</li>
        </ul>
      </div>
      <div class="brand-chart" aria-hidden="true">
        <span style="height: 26%"></span>
        <span style="height: 44%"></span>
        <span style="height: 36%"></span>
        <span style="height: 58%"></span>
        <span style="height: 48%"></span>
        <span style="height: 72%"></span>
        <span style="height: 60%"></span>
        <span style="height: 86%"></span>
      </div>
    </section>

    <main class="form-panel">
      <div class="login-card">
        <h2>账号登录</h2>
        <div class="login-field">
          <label>账号</label>
          <n-input
            v-model:value="empNo"
            size="large"
            placeholder="请输入账号"
            autofocus
            :input-props="{ autocomplete: 'username' }"
            @keyup.enter="submit"
          >
            <template #prefix>
              <n-icon :size="16" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <circle cx="12" cy="8" r="4" />
                  <path d="M4 20c0-3.6 3.6-6 8-6s8 2.4 8 6" />
                </svg>
              </n-icon>
            </template>
          </n-input>
        </div>
        <div class="login-field">
          <label>密码</label>
          <n-input
            v-model:value="password"
            type="password"
            size="large"
            show-password-on="click"
            placeholder="请输入密码"
            :input-props="{ autocomplete: 'current-password' }"
            @keyup.enter="submit"
          >
            <template #prefix>
              <n-icon :size="16" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="4" y="10" width="16" height="10" rx="2" />
                  <path d="M8 10V7a4 4 0 0 1 8 0v3" />
                </svg>
              </n-icon>
            </template>
          </n-input>
        </div>
        <div class="login-remember">
          <n-checkbox v-model:checked="remember">记住我</n-checkbox>
        </div>
        <p v-if="error" class="login-error">{{ error }}</p>
        <n-button type="primary" size="large" block :loading="pending" @click="submit">登录</n-button>
      </div>
      <p v-if="envLabel" class="login-env">{{ envLabel }}</p>
    </main>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  min-height: 100vh;
  background: var(--bg);
}

.brand-panel {
  position: relative;
  flex: 0 0 60%;
  display: flex;
  align-items: center;
  overflow: hidden;
  padding: 64px clamp(48px, 6vw, 96px);
  color: #fff;
  background: linear-gradient(155deg, #0a1a3c 0%, #12306a 55%, #1b4a9e 100%);
}

.brand-glow {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
}

.brand-glow-a {
  width: 560px;
  height: 560px;
  top: -180px;
  right: -200px;
  background: radial-gradient(circle, rgba(74, 131, 240, 0.55), transparent 65%);
}

.brand-glow-b {
  width: 440px;
  height: 440px;
  bottom: -200px;
  left: -180px;
  background: radial-gradient(circle, rgba(15, 157, 118, 0.32), transparent 65%);
}

.brand-content {
  position: relative;
  z-index: 1;
  max-width: 470px;
}

.brand-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 54px;
  height: 54px;
  margin-bottom: 28px;
  border-radius: 15px;
  border: 1px solid rgba(255, 255, 255, 0.2);
  background: rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(6px);
}

.brand-content h1 {
  margin: 0 0 16px;
  font-size: clamp(28px, 3vw, 36px);
  font-weight: 700;
  letter-spacing: 0.5px;
}

.brand-desc {
  margin: 0 0 38px;
  font-size: 15px;
  line-height: 1.85;
  color: rgba(255, 255, 255, 0.72);
}

.brand-points {
  display: grid;
  gap: 14px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 14px;
  color: rgba(255, 255, 255, 0.86);
}

.brand-points li {
  display: flex;
  align-items: center;
  gap: 10px;
}

.brand-points .dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #7fb0ff;
  box-shadow: 0 0 0 4px rgba(127, 176, 255, 0.16);
}

.brand-chart {
  position: absolute;
  right: 48px;
  bottom: 0;
  display: flex;
  align-items: flex-end;
  gap: 10px;
  height: 190px;
  opacity: 0.3;
  pointer-events: none;
}

.brand-chart span {
  width: 14px;
  border-radius: 6px 6px 0 0;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.8), rgba(255, 255, 255, 0.04));
}

.form-panel {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 18px;
  padding: 48px 24px;
}

.login-card {
  width: 100%;
  max-width: 400px;
  padding: 40px 36px 32px;
  border: 1px solid var(--line);
  border-radius: 16px;
  background: var(--card);
  box-shadow: 0 24px 60px rgba(16, 24, 40, 0.08);
}

.login-card h2 {
  margin: 0 0 28px;
  font-size: 22px;
  letter-spacing: 0.3px;
}

.login-field {
  margin-bottom: 18px;
}

.login-field label {
  display: block;
  margin-bottom: 8px;
  font-size: 13px;
  color: var(--muted);
}

.login-remember {
  margin: 0 0 18px;
  font-size: 13px;
}

.login-error {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--bad);
}

.login-env {
  margin: 0;
  font-size: 12px;
  color: var(--muted);
}

@media (max-width: 900px) {
  .login-page {
    display: block;
    background:
      radial-gradient(800px 420px at 15% -10%, rgba(47, 111, 235, 0.16), transparent 62%),
      linear-gradient(180deg, #eef4ff 0%, var(--bg) 42%);
  }

  .brand-panel {
    display: none;
  }

  .form-panel {
    min-height: 100vh;
    padding: 32px 18px;
  }

  .login-card {
    box-shadow: 0 16px 42px rgba(16, 24, 40, 0.1);
  }
}
</style>
