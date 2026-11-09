<script setup>
import { onMounted, ref } from 'vue'
import { errorMessage } from '../api/http'
import {
  clearSettings,
  getSettings,
  saveSettings,
  testChat,
} from '../api/userLlm'

const PROVIDERS = [
  { value: 'deepseek', label: 'DeepSeek' },
  { value: 'zhipu', label: '智谱 GLM' },
  { value: 'qwen', label: '通义千问' },
  { value: 'moonshot', label: '月之暗面 Kimi' },
  { value: 'custom', label: '自定义（OpenAI 兼容）' },
]

// 选中预设时自动填地址与模型；custom 不提供默认值
const PRESETS = {
  deepseek: { baseUrl: 'https://api.deepseek.com', model: 'deepseek-chat' },
  zhipu: { baseUrl: 'https://open.bigmodel.cn/api/paas/v4', model: 'glm-4-flash' },
  qwen: { baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', model: 'qwen-plus' },
  moonshot: { baseUrl: 'https://api.moonshot.cn/v1', model: 'moonshot-v1-8k' },
}

const provider = ref('deepseek')
const baseUrl = ref('')
const model = ref('')
const apiKey = ref('')
const apiKeyMasked = ref('')
const configured = ref(false)

const loading = ref(false)
const saving = ref(false)
const clearing = ref(false)
const testing = ref(false)
const error = ref('')
const notice = ref('')
const testResult = ref(null)

onMounted(load)

async function load() {
  loading.value = true
  error.value = ''
  try {
    apply(await getSettings())
  } catch (e) {
    error.value = errorMessage(e, '加载 API 设置失败')
  } finally {
    loading.value = false
  }
}

function apply(data) {
  provider.value = PROVIDERS.some((item) => item.value === data.provider)
    ? data.provider
    : 'custom'
  baseUrl.value = data.baseUrl ?? ''
  model.value = data.model ?? ''
  apiKeyMasked.value = data.apiKeyMasked ?? ''
  configured.value = !!data.configured
}

function onProviderChange() {
  const preset = PRESETS[provider.value]
  baseUrl.value = preset ? preset.baseUrl : ''
  model.value = preset ? preset.model : ''
}

async function save() {
  if (saving.value) return
  if (!baseUrl.value.trim() || !model.value.trim()) {
    error.value = 'Base URL 和 Model 都不能为空'
    return
  }
  saving.value = true
  error.value = ''
  notice.value = ''
  testResult.value = null
  try {
    const data = await saveSettings({
      provider: provider.value,
      baseUrl: baseUrl.value.trim(),
      model: model.value.trim(),
      apiKey: apiKey.value.trim(),
    })
    apply(data)
    apiKey.value = ''
    notice.value = '已保存，问答时会使用这份配置。'
  } catch (e) {
    error.value = errorMessage(e, '保存失败')
  } finally {
    saving.value = false
  }
}

async function clear() {
  const ok = window.confirm('确认清除你的大模型配置？清除后问答将无法调用模型，需要重新填写 Key。')
  if (!ok) return
  clearing.value = true
  error.value = ''
  notice.value = ''
  testResult.value = null
  try {
    await clearSettings()
    apiKey.value = ''
    await load()
    notice.value = '已清除配置。'
  } catch (e) {
    error.value = errorMessage(e, '清除配置失败')
  } finally {
    clearing.value = false
  }
}

async function test() {
  if (testing.value) return
  testing.value = true
  testResult.value = null
  try {
    const data = await testChat('你好')
    const preview = String(data.content ?? '').slice(0, 60)
    testResult.value = { ok: true, text: `连接成功（模型 ${data.model}）：${preview}` }
  } catch (e) {
    testResult.value = { ok: false, text: errorMessage(e, '测试连接失败') }
  } finally {
    testing.value = false
  }
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>API 设置</h2>
      <p class="subtitle">
        每个账号使用自己的大模型 Key，问答消耗的是你自己的额度，站长看不到明文 Key。
      </p>
    </header>

    <section class="card">
      <div class="section-header">
        <h3>我的大模型</h3>
        <span v-if="configured" class="badge badge-chunked">已配置</span>
        <span v-else class="badge badge-pending">未配置</span>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <template v-else>
        <label class="field">
          <span class="field-label">服务商</span>
          <select v-model="provider" @change="onProviderChange">
            <option v-for="item in PROVIDERS" :key="item.value" :value="item.value">
              {{ item.label }}
            </option>
          </select>
        </label>

        <label class="field">
          <span class="field-label">Base URL</span>
          <input v-model="baseUrl" type="text" placeholder="https://api.deepseek.com" />
        </label>

        <label class="field">
          <span class="field-label">Model</span>
          <input v-model="model" type="text" placeholder="deepseek-chat" />
        </label>

        <label class="field">
          <span class="field-label">API Key</span>
          <input
            v-model="apiKey"
            type="password"
            autocomplete="new-password"
            :placeholder="configured ? '留空则保留现有 Key' : '粘贴你自己的 API Key'"
          />
        </label>

        <p v-if="configured" class="hint">
          当前 Key：{{ apiKeyMasked || '已保存' }}（<span class="status-ok">已配置</span>）
        </p>
        <p v-else class="hint">还没有配置 Key，首次保存必须填写。</p>

        <div class="settings-actions">
          <button class="primary-button" :disabled="saving" @click="save">
            {{ saving ? '保存中…' : '保存' }}
          </button>
          <button class="ghost-button" :disabled="testing || !configured" @click="test">
            {{ testing ? '测试中…' : '测试连接' }}
          </button>
          <button class="danger-button" :disabled="clearing || !configured" @click="clear">
            {{ clearing ? '清除中…' : '清除配置' }}
          </button>
        </div>

        <p class="hint">测试连接使用已保存的配置；改了地址或 Key 请先保存再测试。</p>

        <p v-if="testResult" class="message" :class="testResult.ok ? 'success' : 'error'">
          {{ testResult.text }}
        </p>
        <p v-if="error" class="message error">{{ error }}</p>
        <p v-if="notice" class="message success">{{ notice }}</p>
      </template>
    </section>
  </main>
</template>
