<script setup>
import { onMounted, reactive, ref } from 'vue'
import { errorMessage } from '../api/http'
import {
  createProfile,
  deleteProfile,
  getSettings,
  listProfiles,
  setDefaultProfile,
  testChat,
  updateProfile,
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

const profiles = ref([])
const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const error = ref('')
const notice = ref('')
const testResult = ref(null)
const editingId = ref(null)
const configured = ref(false)

const form = reactive({
  name: '',
  provider: 'deepseek',
  baseUrl: PRESETS.deepseek.baseUrl,
  model: PRESETS.deepseek.model,
  apiKey: '',
  inputPrice: '',
  outputPrice: '',
})

onMounted(load)

async function load() {
  loading.value = true
  error.value = ''
  try {
    profiles.value = await listProfiles()
    const legacy = await getSettings()
    configured.value = !!legacy.configured
  } catch (e) {
    error.value = errorMessage(e, '加载 API 设置失败')
  } finally {
    loading.value = false
  }
}

function onProviderChange() {
  const preset = PRESETS[form.provider]
  form.baseUrl = preset ? preset.baseUrl : ''
  form.model = preset ? preset.model : ''
}

function resetForm() {
  editingId.value = null
  form.name = ''
  form.provider = 'deepseek'
  form.baseUrl = PRESETS.deepseek.baseUrl
  form.model = PRESETS.deepseek.model
  form.apiKey = ''
  form.inputPrice = ''
  form.outputPrice = ''
  error.value = ''
}

function startEdit(profile) {
  editingId.value = profile.id
  form.name = profile.name
  form.provider = PROVIDERS.some((item) => item.value === profile.provider)
    ? profile.provider
    : 'custom'
  form.baseUrl = profile.baseUrl
  form.model = profile.model
  form.inputPrice = profile.inputPrice ?? ''
  form.outputPrice = profile.outputPrice ?? ''
  form.apiKey = ''
  notice.value = ''
  error.value = ''
}

function payload() {
  return {
    name: form.name.trim(),
    provider: form.provider,
    baseUrl: form.baseUrl.trim(),
    model: form.model.trim(),
    apiKey: form.apiKey.trim() || null,
    inputPrice: form.inputPrice === '' ? null : Number(form.inputPrice),
    outputPrice: form.outputPrice === '' ? null : Number(form.outputPrice),
  }
}

async function submit() {
  if (saving.value) return
  if (!form.name.trim() || !form.baseUrl.trim() || !form.model.trim()) {
    error.value = '名称、Base URL、Model 都不能为空'
    return
  }
  if (!editingId.value && !form.apiKey.trim()) {
    error.value = '新增档案必须填写 API Key'
    return
  }
  saving.value = true
  error.value = ''
  notice.value = ''
  testResult.value = null
  try {
    if (editingId.value) {
      await updateProfile(editingId.value, payload())
      notice.value = '档案已更新。'
    } else {
      await createProfile(payload())
      notice.value = '档案已新增，聊天页可直接切换。'
    }
    resetForm()
    await load()
  } catch (e) {
    error.value = errorMessage(e, '保存失败')
  } finally {
    saving.value = false
  }
}

async function makeDefault(profile) {
  error.value = ''
  notice.value = ''
  try {
    await setDefaultProfile(profile.id)
    notice.value = `已把「${profile.name}」设为默认。`
    await load()
  } catch (e) {
    error.value = errorMessage(e, '设为默认失败')
  }
}

async function remove(profile) {
  const ok = window.confirm(
    `确认删除模型档案「${profile.name}」？\n\n默认档案不能删除，请先把其他档案设为默认。`,
  )
  if (!ok) return
  error.value = ''
  notice.value = ''
  try {
    await deleteProfile(profile.id)
    if (editingId.value === profile.id) resetForm()
    notice.value = '已删除。'
    await load()
  } catch (e) {
    error.value = errorMessage(e, '删除失败')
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
        可以保存多个模型档案，聊天时随手切换。
      </p>
    </header>

    <section class="card">
      <div class="section-header">
        <h3>我的模型档案</h3>
        <span v-if="configured" class="badge badge-chunked">已配置</span>
        <span v-else class="badge badge-pending">未配置</span>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="profiles.length === 0" class="hint">
        还没有模型档案。下面填一套「地址 + 模型 + Key」，保存后就能问答。
      </p>
      <ul v-else class="profile-list">
        <li v-for="item in profiles" :key="item.id" class="profile-row">
          <div class="profile-main">
            <div class="profile-title">
              <strong>{{ item.name }}</strong>
              <span v-if="item.isDefault" class="badge badge-chunked">默认</span>
            </div>
            <p class="hint">
              {{ item.model }} · {{ item.baseUrl }} · Key {{ item.apiKeyMasked }}
            </p>
            <p v-if="item.inputPrice !== null || item.outputPrice !== null" class="hint">
              估价：输入 {{ item.inputPrice ?? '—' }} 元/百万 token，输出
              {{ item.outputPrice ?? '—' }} 元/百万 token
            </p>
          </div>
          <div class="profile-actions">
            <button class="ghost-button" @click="startEdit(item)">编辑</button>
            <button
              v-if="!item.isDefault"
              class="ghost-button"
              @click="makeDefault(item)"
            >
              设为默认
            </button>
            <button
              v-if="!item.isDefault"
              class="danger-button"
              @click="remove(item)"
            >
              删除
            </button>
          </div>
        </li>
      </ul>
    </section>

    <section class="card">
      <div class="section-header">
        <h3>{{ editingId ? '编辑档案' : '新增档案' }}</h3>
        <button v-if="editingId" class="ghost-button" @click="resetForm">取消编辑</button>
      </div>

      <label class="field">
        <span class="field-label">档案名称</span>
        <input v-model="form.name" type="text" maxlength="50" placeholder="例如：DeepSeek 主力" />
      </label>

      <label class="field">
        <span class="field-label">服务商</span>
        <select v-model="form.provider" @change="onProviderChange">
          <option v-for="item in PROVIDERS" :key="item.value" :value="item.value">
            {{ item.label }}
          </option>
        </select>
      </label>

      <label class="field">
        <span class="field-label">Base URL</span>
        <input v-model="form.baseUrl" type="text" placeholder="https://api.deepseek.com" />
      </label>

      <label class="field">
        <span class="field-label">Model</span>
        <input v-model="form.model" type="text" placeholder="deepseek-chat" />
      </label>

      <label class="field">
        <span class="field-label">API Key</span>
        <input
          v-model="form.apiKey"
          type="password"
          autocomplete="new-password"
          :placeholder="editingId ? '留空则保留现有 Key' : '粘贴你自己的 API Key'"
        />
      </label>

      <div class="price-row">
        <label class="field">
          <span class="field-label">输入价格（元/百万 token）</span>
          <input v-model="form.inputPrice" type="number" min="0" step="0.0001" placeholder="可留空" />
        </label>
        <label class="field">
          <span class="field-label">输出价格（元/百万 token）</span>
          <input v-model="form.outputPrice" type="number" min="0" step="0.0001" placeholder="可留空" />
        </label>
      </div>
      <p class="hint">价格留空也能用，只是用量页不显示估算费用。</p>

      <div class="settings-actions">
        <button class="primary-button" :disabled="saving" @click="submit">
          {{ saving ? '正在测试连接…' : editingId ? '保存修改' : '新增档案' }}
        </button>
        <button class="ghost-button" :disabled="testing || !configured" @click="test">
          {{ testing ? '测试中…' : '测试默认档案连接' }}
        </button>
      </div>
      <p class="hint">
        保存时会用这套「地址 + 模型 + Key」真实调用一次模型（最多等 8 秒），
        连不通会直接拒绝保存并提示原因。测试连接按钮只测已保存的默认档案。
      </p>

      <p v-if="testResult" class="message" :class="testResult.ok ? 'success' : 'error'">
        {{ testResult.text }}
      </p>
      <p v-if="error" class="message error">{{ error }}</p>
      <p v-if="notice" class="message success">{{ notice }}</p>
    </section>
  </main>
</template>

<style scoped>
.profile-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.profile-row {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 14px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface);
}

.profile-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.profile-actions {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  flex-shrink: 0;
}

.price-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
</style>
