<script setup>
import { computed, onMounted, ref } from 'vue'
import { getUsageRecords, getUsageSummary } from '../api/usage'
import { errorMessage } from '../api/http'

const days = ref(7)
const summary = ref(null)
const records = ref([])
const loading = ref(false)
const loadError = ref('')

const rangeOptions = [
  { value: 7, label: '近 7 天' },
  { value: 30, label: '近 30 天' },
]

const cards = computed(() => {
  const data = summary.value
  if (!data) return []
  return [
    { label: '请求次数', value: formatNumber(data.requests) },
    { label: '缓存命中', value: formatNumber(data.cachedRequests) },
    { label: '输入 token', value: formatNumber(data.inputTokens) },
    { label: '输出 token', value: formatNumber(data.outputTokens) },
    { label: '估算记录', value: formatNumber(data.estimatedRequests) },
    { label: '估算费用', value: formatCost(data.cost) },
  ]
})

onMounted(load)

async function load() {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const [summaryData, recordData] = await Promise.all([
      getUsageSummary(days.value),
      getUsageRecords(50),
    ])
    summary.value = summaryData
    records.value = recordData
  } catch (e) {
    loadError.value = errorMessage(e, '加载用量失败')
  } finally {
    loading.value = false
  }
}

async function changeRange(value) {
  if (days.value === value) return
  days.value = value
  await load()
}

function formatNumber(value) {
  return Number(value || 0).toLocaleString('zh-CN')
}

function formatCost(value) {
  if (value === null || value === undefined) return '—'
  return `¥${Number(value).toFixed(4)}`
}

function formatTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('zh-CN', { hour12: false })
}

function callTypeLabel(value) {
  return (
    {
      CHAT_SYNC: '问答（同步）',
      CHAT_STREAM: '问答（流式）',
      DEBUG: '调试',
      EVAL: '评测',
      EVAL_JUDGE: '自动评分',
      QUIZ_GENERATE: '出题',
      ANALYSIS: '外部分析',
    }[value] || value
  )
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>用量与花费</h2>
      <p class="subtitle">
        每次真实调用大模型都会记一条流水；厂商没返回 token 时按字符估算并标注「估算」。缓存命中不计 token。
      </p>
    </header>

    <section class="card usage-card">
      <div class="section-header">
        <div class="range-switch">
          <button
            v-for="option in rangeOptions"
            :key="option.value"
            class="ghost-button"
            :class="{ active: days === option.value }"
            :disabled="loading"
            @click="changeRange(option.value)"
          >
            {{ option.label }}
          </button>
        </div>
        <button class="ghost-button" :disabled="loading" @click="load">刷新</button>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="loadError" class="message error">{{ loadError }}</p>

      <template v-else>
        <div class="usage-stats">
          <div v-for="card in cards" :key="card.label" class="usage-stat">
            <span class="usage-stat-label">{{ card.label }}</span>
            <strong class="usage-stat-value">{{ card.value }}</strong>
          </div>
        </div>

        <div>
          <h3>按模型汇总</h3>
          <p v-if="!summary?.byModel?.length" class="hint">这个时间段还没有调用记录。</p>
          <div v-else class="table-scroll">
            <table class="user-table">
              <thead>
                <tr>
                  <th>模型</th>
                  <th>请求次数</th>
                  <th>输入 token</th>
                  <th>输出 token</th>
                  <th>估算费用</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in summary.byModel" :key="item.model">
                  <td>{{ item.model }}</td>
                  <td>{{ formatNumber(item.requests) }}</td>
                  <td>{{ formatNumber(item.inputTokens) }}</td>
                  <td>{{ formatNumber(item.outputTokens) }}</td>
                  <td>{{ formatCost(item.cost) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <div>
          <h3>最近 50 次调用</h3>
          <p v-if="!records.length" class="hint">还没有记录。去问答页提一个问题，这里就会出现流水。</p>
          <div v-else class="table-scroll">
            <table class="user-table">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>模型</th>
                  <th>类型</th>
                  <th>输入</th>
                  <th>输出</th>
                  <th>耗时</th>
                  <th>状态</th>
                  <th>费用</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in records" :key="item.id">
                  <td class="hint">{{ formatTime(item.createdAt) }}</td>
                  <td>{{ item.model }}</td>
                  <td>{{ callTypeLabel(item.callType) }}</td>
                  <td>{{ formatNumber(item.inputTokens) }}</td>
                  <td>{{ formatNumber(item.outputTokens) }}</td>
                  <td>{{ formatNumber(item.latencyMs) }} ms</td>
                  <td>
                    <span v-if="!item.success" class="badge badge-failed">失败</span>
                    <span v-else-if="item.cached" class="badge badge-chunked">缓存命中</span>
                    <span v-else-if="item.estimated" class="badge badge-pending">估算</span>
                    <span v-else class="badge badge-indexed">实测</span>
                  </td>
                  <td>{{ formatCost(item.cost) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-if="records.some((item) => !item.success)" class="hint">
            失败记录的错误详情：{{
              records
                .filter((item) => !item.success && item.errorMessage)
                .map((item) => item.errorMessage)
                .slice(0, 3)
                .join('；') || '无'
            }}
          </p>
        </div>
      </template>
    </section>
  </main>
</template>

<style scoped>
.usage-card {
  max-width: 100%;
}

.range-switch {
  display: flex;
  gap: 8px;
}

.ghost-button.active {
  border-color: var(--accent);
  color: var(--accent);
  font-weight: 600;
}

.usage-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
}

.usage-stat {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  background: var(--bg);
}

.usage-stat-label {
  font-size: 13px;
  color: var(--text);
}

.usage-stat-value {
  font-size: 22px;
  color: var(--text-h);
}

h3 {
  margin-bottom: 8px;
}
</style>
