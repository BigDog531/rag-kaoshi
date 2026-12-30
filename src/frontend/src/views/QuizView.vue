<script setup>
import { RouterLink } from 'vue-router'
import { useQuizSession } from '../composables/useQuizSession'

const {
  ALL_SCOPE,
  MODE_WRONG,
  scope,
  knowledgeBases,
  loadingKbs,
  filters,
  subjectOptions,
  chapterOptions,
  tagOptions,
  hasActiveFilter,
  isWrongMode,
  overview,
  weakPoints,
  practice,
  answers,
  wrongQuestions,
  wrongLoading,
  history,
  historyLoading,
  loading,
  refreshingPractice,
  deletingQuestionId,
  error,
  notice,
  generateCount,
  countOptions,
  generating,
  pollTimedOut,
  job,
  hasScope,
  isAllScope,
  canGenerate,
  noKnowledgeBase,
  answeredCount,
  jobStatusLabel,
  jobStatusClass,
  jobPercent,
  refreshPage,
  loadWeakPoints,
  loadWrongQuestions,
  loadHistory,
  applyFilters,
  resetFilters,
  setMode,
  refreshPractice,
  generate,
  continuePolling,
  choose,
  removeQuestion,
  optionClass,
  masteryLabel,
  formatTime,
  formatDuration,
} = useQuizSession()
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>刷题与复习</h2>
      <p class="subtitle">
        题目只从你上传的资料原文出，作答后才给出答案与原文引用；按到期复习逐步推进，5 次才算掌握。
      </p>
    </header>

    <section class="card quiz-card quiz-toolbar">
      <div class="field">
        <label class="field-label" for="quiz-kb">知识库</label>
        <select id="quiz-kb" v-model="scope" :disabled="loadingKbs || generating">
          <option :value="ALL_SCOPE">全部知识库（含已删除）</option>
          <option v-if="!knowledgeBases.length" value="" disabled>暂无知识库</option>
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
      </div>
      <div class="field">
        <label class="field-label" for="quiz-count">本轮题量</label>
        <select id="quiz-count" v-model.number="generateCount" :disabled="generating">
          <option v-for="count in countOptions" :key="count" :value="count">{{ count }} 道</option>
        </select>
      </div>
      <button class="primary-button" :disabled="!canGenerate" @click="generate">
        {{ generating ? '生成中…' : '生成题目' }}
      </button>
    </section>

    <p v-if="noKnowledgeBase" class="hint">
      还没有知识库。先到
      <RouterLink to="/upload" class="link-button">资料上传</RouterLink>
      建库并上传资料，再回来出题。
    </p>

    <p v-if="isAllScope" class="hint">
      「全部知识库」用于查看和复习已归档记录；出题需先选择具体知识库。
    </p>

    <p v-if="error" class="message error">{{ error }}</p>
    <p v-if="notice" class="message success">{{ notice }}</p>

    <section v-if="hasScope" class="card quiz-card">
      <div class="section-header">
        <h3>筛选与模式</h3>
        <button
          v-if="hasActiveFilter"
          class="ghost-button"
          type="button"
          :disabled="loading"
          @click="resetFilters"
        >
          清除筛选
        </button>
      </div>
      <div class="quiz-filters">
        <div class="field">
          <label class="field-label" for="quiz-subject">科目</label>
          <select id="quiz-subject" v-model="filters.subject" :disabled="loading">
            <option value="">全部科目</option>
            <option v-for="item in subjectOptions" :key="item.name" :value="item.name">
              {{ item.name }}（{{ item.count }}）
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="quiz-chapter">章节</label>
          <select id="quiz-chapter" v-model="filters.chapter" :disabled="loading">
            <option value="">全部章节</option>
            <option v-for="item in chapterOptions" :key="item.name" :value="item.name">
              {{ item.name }}（{{ item.count }}）
            </option>
          </select>
        </div>
        <div class="field">
          <label class="field-label" for="quiz-tag">考点</label>
          <select id="quiz-tag" v-model="filters.tag" :disabled="loading">
            <option value="">全部考点</option>
            <option v-for="item in tagOptions" :key="item.name" :value="item.name">
              {{ item.name }}（{{ item.count }}）
            </option>
          </select>
        </div>
        <button class="ghost-button" type="button" :disabled="loading" @click="applyFilters">
          应用筛选
        </button>
      </div>
      <div class="quiz-mode-switch">
        <button
          class="ghost-button"
          :class="{ active: !isWrongMode }"
          type="button"
          :disabled="loading || generating"
          @click="setMode('smart')"
        >
          正常练习
        </button>
        <button
          class="ghost-button"
          :class="{ active: isWrongMode }"
          type="button"
          :disabled="loading || generating"
          @click="setMode(MODE_WRONG)"
        >
          错题重练
        </button>
        <span class="hint">筛选只作用于当前知识库范围内的题目；错题重练只出最近一次答错的题。</span>
      </div>
    </section>

    <section v-if="generating || job" class="card quiz-card">
      <div class="section-header">
        <strong>出题任务{{ job ? ` #${job.jobId}` : '' }}</strong>
        <span v-if="job" class="badge" :class="jobStatusClass">{{ jobStatusLabel }}</span>
      </div>
      <p v-if="!job" class="hint">正在提交任务…</p>
      <template v-else>
        <div class="progress">
          <div class="progress-bar" :style="{ width: `${jobPercent}%` }"></div>
          <div class="progress-text">
            {{ job.generatedCount }} / {{ job.requestedCount }} 道
            <span v-if="job.failedCount">（失败 {{ job.failedCount }}）</span>
          </div>
        </div>
        <p v-if="job.errorMessage" class="hint">{{ job.errorMessage }}</p>
        <button
          v-if="pollTimedOut"
          class="ghost-button"
          type="button"
          @click="continuePolling"
        >
          继续等待
        </button>
      </template>
    </section>

    <section v-if="hasScope" class="card quiz-card">
      <div class="section-header">
        <h3>学习概览</h3>
        <button class="ghost-button" :disabled="loading" @click="refreshPage">刷新</button>
      </div>
      <div v-if="overview" class="quiz-stats">
        <div class="quiz-stat">
          <span class="quiz-stat-label">今日待复习</span>
          <strong class="quiz-stat-value">{{ overview.dueCount }}</strong>
          <span class="hint">个到期考点标签</span>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">未掌握</span>
          <strong class="quiz-stat-value">{{ overview.unmasteredCount }}</strong>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">已掌握</span>
          <strong class="quiz-stat-value">{{ overview.masteredCount }}</strong>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">未作答</span>
          <strong class="quiz-stat-value">{{ overview.unansweredCount }}</strong>
        </div>
        <div class="quiz-stat">
          <span class="quiz-stat-label">题库总量</span>
          <strong class="quiz-stat-value">{{ overview.totalQuestions }}</strong>
        </div>
      </div>
      <p v-else class="hint">加载中…</p>
    </section>

    <section v-if="hasScope" class="card quiz-card">
      <div class="section-header">
        <div>
          <h3>{{ isWrongMode ? '错题重练' : '今日练习' }}</h3>
          <p class="hint">
            <template v-if="isWrongMode">
              从错题本里挑最近一次答错的题重练（{{ practice.dueCount }} 个待复习标签）；答对后自动移出错题本。
            </template>
            <template v-else>
              到期复习优先（{{ practice.dueCount }} 个标签），不足用未作答新题补足；已答
              {{ answeredCount }} / {{ practice.items.length }}。
            </template>
          </p>
        </div>
        <button
          class="ghost-button"
          :disabled="loading || generating || refreshingPractice"
          @click="refreshPractice"
        >
          {{ refreshingPractice ? '换题中…' : '换一组' }}
        </button>
      </div>

      <p v-if="loading" class="hint">加载中…</p>
      <p v-else-if="!practice.items.length" class="hint">
        {{
          isWrongMode
            ? '当前筛选下没有待重练的错题。先做几道题，答错的题会进入错题本。'
            : '还没有可练习的题目。先点上方「生成题目」，或等待资料解析完成。'
        }}
      </p>

      <article
        v-for="(item, index) in practice.items"
        :key="item.questionId"
        class="quiz-question"
      >
        <div class="quiz-question-head">
          <span class="quiz-index">第 {{ index + 1 }} 题</span>
          <span class="badge" :class="item.review ? 'badge-chunked' : 'badge-pending'">
            {{ item.review ? '到期复习' : isWrongMode ? '错题重练' : '新题' }}
          </span>
          <span class="badge badge-indexed">{{ item.tag }}</span>
          <span v-if="item.subject" class="hint">{{ item.subject }} · {{ item.chapter }}</span>
          <span v-if="item.sourceDeleted" class="badge badge-failed">来源已删除</span>
          <span v-if="item.chapterPath" class="hint">{{ item.chapterPath }}</span>
          <button
            class="danger-button quiz-delete-button"
            type="button"
            :disabled="deletingQuestionId === item.questionId"
            title="删除这道题（作答记录一并删除）"
            @click.stop="removeQuestion(item)"
          >
            {{ deletingQuestionId === item.questionId ? '删除中…' : '删除' }}
          </button>
        </div>

        <p class="quiz-stem">{{ item.stem }}</p>

        <div class="quiz-options">
          <button
            v-for="option in item.options"
            :key="option.key"
            class="quiz-option"
            :class="optionClass(item, option)"
            :disabled="!!answers[item.questionId]?.result || answers[item.questionId]?.submitting"
            @click="choose(item, option.key)"
          >
            <span class="quiz-option-key">{{ option.key }}</span>
            <span>{{ option.text }}</span>
          </button>
        </div>

        <p v-if="answers[item.questionId]?.submitting" class="hint">判分中…</p>
        <p v-if="answers[item.questionId]?.error" class="message error">
          {{ answers[item.questionId].error }}
        </p>

        <div v-if="answers[item.questionId]?.result" class="quiz-result">
          <p
            class="message"
            :class="answers[item.questionId].result.correct ? 'success' : 'error'"
          >
            {{
              answers[item.questionId].result.correct
                ? '答对了'
                : `答错了，正确答案是 ${answers[item.questionId].result.correctOption}`
            }}
          </p>
          <p class="quiz-explanation">{{ answers[item.questionId].result.explanation }}</p>
          <blockquote class="quiz-quote">
            <p class="quiz-quote-label">原文依据</p>
            <p>{{ answers[item.questionId].result.sourceQuote }}</p>
            <p class="hint">
              {{ answers[item.questionId].result.sourceFileName }}
              <span v-if="answers[item.questionId].result.sourceDeleted">
                （来源已删除，以下为出题时快照）
              </span>
            </p>
          </blockquote>
          <details
            v-if="answers[item.questionId].result.sourceExcerpt"
            class="quiz-excerpt"
          >
            <summary>查看出题时的原文快照</summary>
            <pre>{{ answers[item.questionId].result.sourceExcerpt }}</pre>
          </details>
          <p class="quiz-mastery">
            <template v-if="answers[item.questionId].result.mastered">
              已掌握：完成 5 个复习间隔，退出待复习队列。
            </template>
            <template v-else-if="answers[item.questionId].result.correct">
              当前掌握度 {{ answers[item.questionId].result.mastery }}/5，下次复习
              {{ formatTime(answers[item.questionId].result.nextReviewAt) }}。
            </template>
            <template v-else>
              掌握度归零，明天会再次安排这个考点的复习。
            </template>
          </p>
          <div
            v-if="answers[item.questionId].result.taskProgress"
            class="quiz-task-progress"
          >
            <p class="quiz-task-progress-head">
              <span class="badge badge-chunked">专项任务</span>
              <strong>{{ answers[item.questionId].result.taskProgress.title }}</strong>
              <span class="hint">
                进度 {{ answers[item.questionId].result.taskProgress.completedCount }} /
                {{ answers[item.questionId].result.taskProgress.targetCount }}
              </span>
            </p>
            <p
              v-if="answers[item.questionId].result.taskProgress.feedback"
              class="message success"
            >
              {{ answers[item.questionId].result.taskProgress.feedback }}
            </p>
            <RouterLink
              v-if="answers[item.questionId].result.taskProgress.completed"
              to="/learning"
              class="link-button"
            >
              查看学习闭环反馈
            </RouterLink>
          </div>
        </div>
      </article>
    </section>

    <section v-if="hasScope" class="card quiz-card">
      <div class="section-header">
        <div>
          <h3>我的错题</h3>
          <p class="hint">
            共 {{ wrongQuestions.total }} 道；每题只看最近一次作答，最近一次答错才留在错题本，重练答对自动移出。
          </p>
        </div>
        <button class="ghost-button" :disabled="wrongLoading" @click="loadWrongQuestions">
          刷新
        </button>
      </div>
      <p v-if="wrongLoading" class="hint">加载中…</p>
      <p v-else-if="!wrongQuestions.items.length" class="hint">当前没有错题。继续保持。</p>
      <div v-else class="quiz-wrong-list">
        <details
          v-for="item in wrongQuestions.items"
          :key="item.questionId"
          class="quiz-wrong-item"
        >
          <summary>
            <span class="badge badge-failed">错 {{ item.wrongCount }} 次</span>
            <span class="badge badge-indexed">{{ item.tag }}</span>
            <span v-if="item.subject" class="hint">{{ item.subject }} · {{ item.chapter }}</span>
            <span class="quiz-wrong-stem">{{ item.stem }}</span>
          </summary>
          <div class="quiz-wrong-body">
            <p class="quiz-stem">{{ item.stem }}</p>
            <ul class="quiz-wrong-options">
              <li v-for="option in item.options" :key="option.key">
                <strong>{{ option.key }}.</strong> {{ option.text }}
              </li>
            </ul>
            <p class="message error">你上次选了 {{ item.selectedOption || '—' }}，正确答案是 {{ item.correctOption }}</p>
            <p class="quiz-explanation">{{ item.explanation }}</p>
            <blockquote class="quiz-quote">
              <p class="quiz-quote-label">原文依据</p>
              <p>{{ item.sourceQuote }}</p>
              <p class="hint">
                {{ item.sourceFileName }}
                <span v-if="item.sourceDeleted">（来源已删除，以下为出题时快照）</span>
              </p>
            </blockquote>
            <p class="hint">最近答错时间：{{ formatTime(item.lastWrongAt) }}</p>
          </div>
        </details>
      </div>
    </section>

    <section v-if="hasScope" class="card quiz-card">
      <div class="section-header">
        <div>
          <h3>作答历史</h3>
          <p class="hint">
            共 {{ history.total }} 条，答对 {{ history.correctCount }} 条，正确率
            {{ (history.accuracy * 100).toFixed(1) }}%，平均用时
            {{ formatDuration(history.avgDurationMs) }}。
          </p>
        </div>
        <button class="ghost-button" :disabled="historyLoading" @click="loadHistory(history.page || 1)">
          刷新
        </button>
      </div>
      <p v-if="historyLoading" class="hint">加载中…</p>
      <p v-else-if="!history.items.length" class="hint">还没有作答记录。做完题目后会出现在这里。</p>
      <template v-else>
        <div class="table-scroll">
          <table class="user-table">
            <thead>
              <tr>
                <th>题目</th>
                <th>科目 / 章节</th>
                <th>结果</th>
                <th>用时</th>
                <th>作答时间</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in history.items" :key="item.recordId">
                <td>
                  <span class="user-name">{{ item.stem }}</span>
                  <div class="hint">{{ item.tag }}</div>
                </td>
                <td class="hint">{{ item.subject || '—' }} / {{ item.chapter || '—' }}</td>
                <td>
                  <span class="badge" :class="item.correct ? 'badge-indexed' : 'badge-failed'">
                    {{ item.correct ? '答对' : `答错（选 ${item.selectedOption}，应选 ${item.correctOption}）` }}
                  </span>
                </td>
                <td class="hint">{{ formatDuration(item.durationMs) }}</td>
                <td class="hint">{{ formatTime(item.answeredAt) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="quiz-pager">
          <button
            class="ghost-button"
            type="button"
            :disabled="historyLoading || (history.page || 1) <= 1"
            @click="loadHistory((history.page || 1) - 1)"
          >
            上一页
          </button>
          <span class="hint">
            第 {{ history.page || 1 }} / {{ Math.max(1, Math.ceil(history.total / (history.size || 20))) }} 页
          </span>
          <button
            class="ghost-button"
            type="button"
            :disabled="historyLoading || (history.page || 1) * (history.size || 20) >= history.total"
            @click="loadHistory((history.page || 1) + 1)"
          >
            下一页
          </button>
        </div>
      </template>
    </section>

    <section v-if="hasScope" class="card quiz-card">
      <div class="section-header">
        <h3>薄弱点</h3>
        <button class="ghost-button" :disabled="loading" @click="loadWeakPoints">刷新</button>
      </div>
      <p v-if="!weakPoints.length" class="hint">答几道题后，这里会按考点标签聚合你的掌握度。</p>
      <div v-else class="table-scroll">
        <table class="user-table">
          <thead>
            <tr>
              <th>标签</th>
              <th>掌握度</th>
              <th>答对</th>
              <th>答错</th>
              <th>下次复习</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="point in weakPoints" :key="point.id">
              <td>
                <span class="user-name">{{ point.tag }}</span>
                <div v-if="point.knowledgeBaseName" class="hint">{{ point.knowledgeBaseName }}</div>
                <div v-else-if="!point.knowledgeBaseId" class="hint">已删除的知识库</div>
                <div v-if="point.chapterPath" class="hint">{{ point.chapterPath }}</div>
              </td>
              <td>
                <span
                  class="badge"
                  :class="point.mastery >= 5 ? 'badge-indexed' : 'badge-pending'"
                >
                  {{ masteryLabel(point.mastery) }}
                </span>
              </td>
              <td>{{ point.correctCount }}</td>
              <td>{{ point.wrongCount }}</td>
              <td class="hint">{{ formatTime(point.nextReviewAt) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </main>
</template>

<style scoped>
.quiz-toolbar {
  flex-direction: row;
  align-items: flex-end;
  flex-wrap: wrap;
}

.quiz-toolbar .field {
  flex: 1;
  min-width: 180px;
}

.quiz-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: flex-end;
}

.quiz-filters .field {
  flex: 1;
  min-width: 150px;
}

.quiz-mode-switch {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}

.quiz-mode-switch .ghost-button.active {
  border-color: var(--accent);
  background: var(--accent-bg);
  color: var(--accent);
}

.quiz-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: 12px;
}

.quiz-stat {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  background: var(--surface-2);
}

.quiz-stat-label {
  font-size: 13px;
  color: var(--text);
}

.quiz-stat-value {
  font-size: 22px;
  color: var(--text-h);
}

.quiz-question-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.quiz-delete-button {
  margin-left: auto;
  min-height: 26px;
  padding: 0 10px;
  font-size: 12px;
}

.quiz-index {
  font-weight: 700;
  color: var(--text-h);
}

.quiz-stem {
  color: var(--text-h);
  font-size: 16px;
  line-height: 1.7;
}

.quiz-options {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quiz-option {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  text-align: left;
  font: inherit;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface-2);
  color: var(--text-h);
  cursor: pointer;
}

.quiz-option:hover:not(:disabled) {
  border-color: var(--accent-border);
}

.quiz-option.selected {
  border-color: var(--accent);
  background: var(--accent-bg);
}

.quiz-option.correct {
  border-color: var(--ok-border);
  background: var(--ok-bg);
  color: var(--ok);
}

.quiz-option.wrong {
  border-color: var(--danger-border);
  background: var(--danger-bg);
  color: var(--danger);
}

.quiz-option:disabled {
  cursor: default;
}

.quiz-option-key {
  font-weight: 700;
}

.quiz-result {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quiz-explanation {
  color: var(--text-h);
  line-height: 1.7;
}

.quiz-quote {
  margin: 0;
  padding: 10px 12px;
  border-left: 3px solid var(--accent);
  border-radius: 0 8px 8px 0;
  background: var(--code-bg);
  font-size: 14px;
  line-height: 1.7;
}

.quiz-quote-label {
  font-weight: 600;
  color: var(--text-h);
  margin-bottom: 4px;
}

.quiz-excerpt summary {
  cursor: pointer;
  font-size: 13px;
  color: var(--accent);
  font-weight: 600;
}

.quiz-excerpt pre {
  white-space: pre-wrap;
  word-break: break-word;
  font: 13px/1.7 var(--sans);
  background: var(--code-bg);
  padding: 10px;
  border-radius: 8px;
  max-height: 260px;
  overflow: auto;
}

.quiz-mastery {
  font-size: 13px;
  color: var(--text);
}

.quiz-task-progress {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--accent-border);
  border-radius: 10px;
  background: var(--accent-bg);
}

.quiz-task-progress-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  color: var(--text-h);
}

.quiz-wrong-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quiz-wrong-item {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 10px 12px;
  background: var(--surface-2);
}

.quiz-wrong-item summary {
  cursor: pointer;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.quiz-wrong-stem {
  color: var(--text-h);
  font-weight: 600;
}

.quiz-wrong-body {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quiz-wrong-options {
  margin: 0;
  padding-left: 18px;
  color: var(--text);
  line-height: 1.7;
}

.quiz-pager {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 10px;
}
</style>
