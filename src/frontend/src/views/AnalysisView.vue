<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { analyze, confirmAnalysis, splitInput } from '../api/analysis'
import { errorMessage } from '../api/http'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading: loadingKbs } = store

const rawText = ref('')
const question = ref('')
const externalAnswer = ref('')
const userAnswer = ref('')
const note = ref('')
const strategy = ref('')

const splitting = ref(false)
const analyzing = ref(false)
const confirming = ref(false)
const error = ref('')
const notice = ref('')
const result = ref(null)
const selectedIndexes = ref([])
const confirmResult = ref(null)

const errorItems = computed(
  () => result.value?.items.filter((item) => item.verdict === 'ERROR') ?? [],
)
const canAnalyze = computed(
  () =>
    Boolean(selectedKbId.value) &&
    question.value.trim().length >= 2 &&
    externalAnswer.value.trim().length >= 10 &&
    !analyzing.value,
)
const strategyLabel = computed(
  () =>
    ({
      MARKERS: '已按“题目 / 回答 / 我的作答”标记拆分',
      SEPARATORS: '已按分隔线拆分',
      LEADING_QUESTION: '已按首行问题 + 后续内容拆分',
      PARAGRAPHS: '已按空行分段',
    })[strategy.value] || '',
)

const verdictMeta = {
  CORRECT: { label: '正确', badge: 'badge-correct' },
  HAS_ERROR: { label: '有错误', badge: 'badge-error' },
  NOT_COVERED: { label: '资料未覆盖', badge: 'badge-muted' },
  ERROR: { label: '错误', badge: 'badge-error' },
}

function verdictLabel(value) {
  return verdictMeta[value]?.label || value
}

function verdictClass(value) {
  return verdictMeta[value]?.badge || 'badge-muted'
}

function itemVerdictLabel(item) {
  return verdictMeta[item.verdict]?.label || item.verdict
}

onMounted(() => store.load())

// store.load() 回填默认库时会触发一次 selectedKbId 变化；首次回填不清空，
// 避免用户在列表加载完成前已粘贴的内容被丢掉。之后再换库才清空旧结果。
let kbInitialized = Boolean(selectedKbId.value)
watch(selectedKbId, () => {
  if (!kbInitialized) {
    kbInitialized = true
    return
  }
  rawText.value = ''
  question.value = ''
  externalAnswer.value = ''
  userAnswer.value = ''
  note.value = ''
  strategy.value = ''
  result.value = null
  confirmResult.value = null
  selectedIndexes.value = []
  error.value = ''
  notice.value = ''
})

async function split() {
  if (!rawText.value.trim()) return
  splitting.value = true
  error.value = ''
  notice.value = ''
  try {
    const data = await splitInput(rawText.value)
    question.value = data.question
    externalAnswer.value = data.externalAnswer
    userAnswer.value = data.userAnswer
    strategy.value = data.strategy
    result.value = null
    confirmResult.value = null
    selectedIndexes.value = []
  } catch (e) {
    error.value = errorMessage(e, '拆分失败')
  } finally {
    splitting.value = false
  }
}

async function runAnalysis() {
  if (!canAnalyze.value) return
  analyzing.value = true
  error.value = ''
  notice.value = ''
  result.value = null
  confirmResult.value = null
  selectedIndexes.value = []
  try {
    result.value = await analyze({
      knowledgeBaseId: Number(selectedKbId.value),
      question: question.value,
      externalAnswer: externalAnswer.value,
      userAnswer: userAnswer.value,
      note: note.value,
    })
    selectedIndexes.value = result.value.items
      .filter((item) => item.verdict === 'ERROR')
      .map((item) => item.index)
  } catch (e) {
    error.value = errorMessage(e, '分析失败')
  } finally {
    analyzing.value = false
  }
}

async function confirmWrite() {
  if (!result.value || selectedIndexes.value.length === 0) return
  confirming.value = true
  error.value = ''
  notice.value = ''
  try {
    confirmResult.value = await confirmAnalysis(result.value.analysisId, selectedIndexes.value)
    notice.value = confirmResult.value.alreadyConfirmed
      ? '这条分析已经确认过，没有重复写入。'
      : '确认完成，薄弱点已更新。'
  } catch (e) {
    error.value = errorMessage(e, '写入薄弱点失败')
  } finally {
    confirming.value = false
  }
}
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>外部问答分析</h2>
      <p class="subtitle">
        把一段外部 AI 对话粘进来，对照当前知识库资料逐条核对：哪句对、哪句错、哪句资料没讲。
        分析本身不写薄弱点，勾选确认后才进入复习队列。
      </p>
    </header>

    <section class="card">
      <div class="field">
        <label class="field-label" for="analysis-kb">知识库</label>
        <select
          id="analysis-kb"
          :value="selectedKbId"
          :disabled="analyzing || loadingKbs"
          @change="store.select($event.target.value)"
        >
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
        <p v-if="!loadingKbs && knowledgeBases.length === 0" class="hint">
          还没有知识库，先去
          <RouterLink to="/knowledge-bases">新建知识库并上传资料</RouterLink>
          。
        </p>
      </div>

      <div class="field">
        <label class="field-label" for="analysis-raw">粘贴对话原文</label>
        <textarea
          id="analysis-raw"
          v-model="rawText"
          rows="6"
          :disabled="analyzing"
          placeholder="例如：&#10;题目：CSMA/CD 的适用场景是什么？&#10;回答：CSMA/CD 用于无线局域网……&#10;我的作答：……"
        ></textarea>
        <div class="row-actions">
          <button
            type="button"
            class="ghost-button"
            :disabled="splitting || analyzing || !rawText.trim()"
            @click="split"
          >
            {{ splitting ? '拆分中…' : '自动拆成三栏' }}
          </button>
          <span v-if="strategyLabel" class="hint">{{ strategyLabel }}；三栏可手动修改。</span>
        </div>
      </div>

      <div class="field-grid">
        <div class="field">
          <label class="field-label" for="analysis-question">题目</label>
          <textarea
            id="analysis-question"
            v-model="question"
            rows="3"
            maxlength="2000"
            :disabled="analyzing"
            placeholder="这段对话在讨论什么"
          ></textarea>
        </div>
        <div class="field">
          <label class="field-label" for="analysis-external">待判定内容</label>
          <textarea
            id="analysis-external"
            v-model="externalAnswer"
            rows="7"
            maxlength="8000"
            :disabled="analyzing"
            placeholder="外部模型或他人的回答"
          ></textarea>
        </div>
        <div class="field">
          <label class="field-label" for="analysis-mine">我的作答（选填）</label>
          <textarea
            id="analysis-mine"
            v-model="userAnswer"
            rows="5"
            maxlength="4000"
            :disabled="analyzing"
            placeholder="只做一句总评，用于抽薄弱点"
          ></textarea>
        </div>
      </div>

      <div class="field">
        <label class="field-label" for="analysis-note">备注（选填）</label>
        <input
          id="analysis-note"
          v-model="note"
          type="text"
          maxlength="500"
          :disabled="analyzing"
          placeholder="例如：这是某 AI 的回答，重点核对它说的帧长"
        />
      </div>

      <p v-if="error" class="form-error">{{ error }}</p>
      <p v-if="notice" class="hint">{{ notice }}</p>

      <div class="row-actions">
        <button class="primary-button" :disabled="!canAnalyze" @click="runAnalysis">
          {{ analyzing ? '分析中，通常需要 10–30 秒…' : '开始分析' }}
        </button>
        <span class="hint">题目至少 2 个字，待判定内容至少 10 个字。</span>
      </div>
    </section>

    <section v-if="result" class="card">
      <div class="section-header">
        <h3>分析结果</h3>
        <span class="badge" :class="verdictClass(result.verdict)">
          {{ verdictLabel(result.verdict) }}
        </span>
      </div>

      <p class="summary-text">{{ result.summary }}</p>
      <p v-if="result.userAnswerComment" class="hint">
        对你作答的点评：{{ result.userAnswerComment }}
      </p>

      <ul v-if="result.items.length" class="item-list">
        <li v-for="item in result.items" :key="item.index" class="item-card">
          <div class="item-head">
            <span class="badge" :class="verdictClass(item.verdict)">
              {{ itemVerdictLabel(item) }}
            </span>
            <span class="item-tag">
              {{ item.tag }}
              <template v-if="item.chapterPath"> · {{ item.chapterPath }}</template>
            </span>
          </div>

          <div class="compare-grid">
            <div class="compare-col">
              <p class="compare-label">对方说法</p>
              <p>{{ item.claim }}</p>
            </div>
            <div v-if="item.sourceQuote" class="compare-col compare-source">
              <p class="compare-label">
                资料原文
                <span v-if="item.fileName" class="hint">（{{ item.fileName }}）</span>
              </p>
              <p>{{ item.sourceQuote }}</p>
            </div>
            <div v-else class="compare-col">
              <p class="compare-label">资料原文</p>
              <p class="hint">资料未覆盖，无法对照。</p>
            </div>
          </div>

          <p v-if="item.correction" class="correction">正确说法：{{ item.correction }}</p>

          <label v-if="item.verdict === 'ERROR'" class="select-item">
            <input v-model="selectedIndexes" type="checkbox" :value="item.index" />
            确认这条错误，写入薄弱点
          </label>
        </li>
      </ul>
      <p v-else class="hint">本次没有逐条判定：资料未覆盖这段内容，未产生错误项。</p>

      <div v-if="errorItems.length" class="confirm-bar">
        <button
          class="primary-button"
          :disabled="confirming || selectedIndexes.length === 0"
          @click="confirmWrite"
        >
          {{ confirming ? '写入中…' : `写入薄弱点（${selectedIndexes.length}）` }}
        </button>
        <span class="hint">同一知识点只计一次；写入后 mastery 归零、明日复习。</span>
      </div>

      <div v-if="confirmResult" class="confirm-result">
        <p>
          {{
            confirmResult.alreadyConfirmed
              ? '这条分析已经确认过，没有重复写入。'
              : `已写入 ${confirmResult.confirmedCount} 个知识点，明日进入复习。`
          }}
        </p>
        <ul v-if="confirmResult.weakPoints.length" class="weak-list">
          <li v-for="point in confirmResult.weakPoints" :key="point.id">
            {{ point.tag }} · mastery {{ point.mastery }} · 错 {{ point.wrongCount }} 次
          </li>
        </ul>
        <RouterLink to="/quiz" class="ghost-button">去刷题页看待复习</RouterLink>
      </div>

      <details v-if="result.citations.length" class="citation-block">
        <summary>引用的资料片段（{{ result.citations.length }}）</summary>
        <ul>
          <li v-for="citation in result.citations" :key="citation.index">
            <span class="citation-index">[{{ citation.index }}]</span>
            {{ citation.fileName }}
            <p class="hint">{{ citation.text }}</p>
          </li>
        </ul>
      </details>
    </section>
  </main>
</template>

<style scoped>
.row-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.field-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.field-grid textarea {
  width: 100%;
  box-sizing: border-box;
}

.summary-text {
  font-size: 15px;
  line-height: 1.7;
}

.item-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.item-card {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  background: var(--surface-2);
}

.item-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.item-tag {
  font-size: 13px;
  color: var(--text);
}

.compare-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.compare-col {
  border-left: 3px solid var(--border);
  padding-left: 10px;
}

.compare-source {
  border-left-color: var(--accent);
}

.compare-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--text);
  margin-bottom: 4px;
}

.correction {
  font-size: 14px;
  color: var(--text-h);
  background: var(--code-bg);
  border-radius: 6px;
  padding: 8px 10px;
}

.select-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  color: var(--text-h);
}

.confirm-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  border-top: 1px solid var(--border);
  padding-top: 12px;
}

.confirm-result {
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.weak-list {
  margin: 0;
  padding-left: 18px;
  font-size: 14px;
}

.citation-block {
  border-top: 1px solid var(--border);
  padding-top: 12px;
  font-size: 14px;
}

.citation-block ul {
  list-style: none;
  margin: 10px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.citation-index {
  font-weight: 600;
  color: var(--accent);
  margin-right: 6px;
}

.form-error {
  color: var(--danger);
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: 6px;
  padding: 8px 10px;
  font-size: 14px;
}

.badge-correct {
  color: var(--ok);
  background: var(--ok-bg);
  border-color: var(--ok-border);
}

.badge-error {
  color: var(--danger);
  background: var(--danger-bg);
  border-color: var(--danger-border);
}

.badge-muted {
  color: var(--text);
  background: var(--surface-3);
  border-color: var(--border);
}

@media (max-width: 900px) {
  .field-grid,
  .compare-grid {
    grid-template-columns: 1fr;
  }
}
</style>
