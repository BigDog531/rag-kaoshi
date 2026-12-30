<script setup>
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { useLearningSession } from '../composables/useLearningSession'

const {
  knowledgeBases,
  loadingKbs,
  selectedKbId,
  hasKb,
  noKnowledgeBase,
  overview,
  weakChapters,
  tasks,
  openTasks,
  doneTasks,
  records,
  recordType,
  loading,
  loadingMore,
  loadingType,
  generating,
  generatingChapter,
  completingId,
  generateCount,
  countOptions,
  error,
  notice,
  hasMoreRecords,
  nextAction,
  refresh,
  setRecordType,
  loadMoreRecords,
  generateTasks,
  completeTask,
  practiceRoute,
  levelLabel,
  levelClass,
  recordTypeLabel,
  formatTime,
} = useLearningSession()

const RECORD_TABS = [
  { value: 'ALL', label: '全部' },
  { value: 'QUIZ', label: '刷题' },
  { value: 'ANALYSIS', label: '资料分析' },
  { value: 'CHAT', label: '知识问答' },
]

const STEPS = [
  { title: '统一学习记录', desc: '问答、刷题、资料分析合流' },
  { title: '薄弱点识别', desc: '按章节聚合答错率与未掌握考点' },
  { title: '针对性复习任务', desc: '按薄弱考点出题或回看资料' },
  { title: '完成记录与反馈', desc: '掌握度变化与正确率反馈' },
  { title: '迭代优化', desc: '根据反馈开启下一轮' },
]

const stepStates = computed(() => {
  const o = overview.value
  const done = [
    !!o && o.records?.total > 0,
    !!o && o.weakChapterCount > 0,
    !!o && (o.openTaskCount > 0 || o.doneTaskCount > 0),
    !!o && o.doneTaskCount > 0,
    !!o && o.doneThisWeek > 0,
  ]
  const firstPending = done.findIndex((flag) => !flag)
  const currentIndex = firstPending === -1 ? STEPS.length - 1 : firstPending
  return done.map((flag, index) => ({
    done: flag,
    current: index === currentIndex,
  }))
})

const weeklyDeltaText = computed(() => {
  const delta = overview.value?.weekly?.accuracyDelta
  if (delta === null || delta === undefined) return '暂无上周对比数据'
  const percent = Math.round(delta * 1000) / 10
  if (percent > 0) return `较前一周 +${percent}%`
  if (percent < 0) return `较前一周 ${percent}%`
  return '与前一周持平'
})

const recordCount = (value) => {
  if (value === 'ALL') return records.value.counts?.total ?? 0
  return records.value.counts?.[value.toLowerCase()] ?? 0
}

const accuracyText = (accuracy) => `${Math.round((accuracy || 0) * 1000) / 10}%`
</script>

<template>
  <main class="page">
    <header class="page-header">
      <h2>学习闭环</h2>
      <p class="subtitle">
        把问答、刷题和资料分析合成一份学习记录，自动找出薄弱章节，按薄弱考点生成复习任务，完成后给出掌握度与正确率反馈，再进入下一轮。
      </p>
    </header>

    <section class="card learning-toolbar">
      <div class="field">
        <label class="field-label" for="learning-kb">知识库</label>
        <select id="learning-kb" v-model="selectedKbId" :disabled="loadingKbs || loading || generating">
          <option v-if="!knowledgeBases.length" value="" disabled>暂无知识库</option>
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
      </div>
      <div class="field">
        <label class="field-label" for="learning-count">本轮任务数</label>
        <select id="learning-count" v-model.number="generateCount" :disabled="generating">
          <option v-for="count in countOptions" :key="count" :value="count">{{ count }} 个</option>
        </select>
      </div>
      <button class="primary-button" type="button" :disabled="!hasKb || generating" @click="generateTasks()">
        {{ generating && !generatingChapter ? '生成中…' : '生成复习任务' }}
      </button>
      <button class="ghost-button" type="button" :disabled="!hasKb || loading" @click="refresh">
        {{ loading ? '刷新中…' : '刷新' }}
      </button>
    </section>

    <p v-if="noKnowledgeBase" class="hint">
      还没有知识库。先到
      <RouterLink to="/upload" class="link-button">资料上传</RouterLink>
      建库并上传资料，再回来查看学习闭环。
    </p>

    <p v-if="error" class="message error">{{ error }}</p>
    <p v-if="notice" class="message success">{{ notice }}</p>

    <section class="card learning-loop-card">
      <div class="section-header">
        <h3>闭环流程</h3>
        <span class="hint">已完成 {{ stepStates.filter((s) => s.done).length }} / {{ STEPS.length }} 步</span>
      </div>
      <ol class="loop-steps">
        <li
          v-for="(step, index) in STEPS"
          :key="step.title"
          class="loop-step"
          :class="{ done: stepStates[index].done, current: stepStates[index].current }"
        >
          <span class="loop-step-index">{{ stepStates[index].done ? '✓' : index + 1 }}</span>
          <div class="loop-step-body">
            <strong>{{ step.title }}</strong>
            <span class="hint">{{ step.desc }}</span>
          </div>
        </li>
      </ol>
    </section>

    <section v-if="hasKb" class="card">
      <div class="section-header">
        <div>
          <h3>闭环总览与下一步</h3>
          <p class="hint">根据当前学习记录与任务进度，给出下一步最该做的事。</p>
        </div>
        <span v-if="nextAction" class="badge badge-chunked">{{ nextAction.code }}</span>
      </div>

      <div v-if="overview" class="next-action">
        <p class="next-action-label">{{ nextAction?.label || '继续学习' }}</p>
        <RouterLink
          v-if="nextAction?.code === 'START_LEARNING'"
          to="/chat"
          class="primary-button"
        >
          去问答
        </RouterLink>
        <button
          v-else-if="nextAction?.code === 'GENERATE_TASKS'"
          class="primary-button"
          type="button"
          :disabled="generating"
          @click="generateTasks()"
        >
          {{ generating ? '生成中…' : '生成复习任务' }}
        </button>
        <a v-else-if="nextAction?.code === 'DO_TASK'" class="primary-button" href="#learning-tasks">
          去完成任务
        </a>
        <button v-else class="ghost-button" type="button" :disabled="loading" @click="refresh">
          刷新看看
        </button>
      </div>

      <div v-if="overview" class="usage-stats learning-stats">
        <div class="usage-stat">
          <span class="usage-stat-label">统一学习记录</span>
          <strong class="usage-stat-value">{{ overview.records.total }}</strong>
          <span class="hint">
            刷题 {{ overview.records.quiz }} · 分析 {{ overview.records.analysis }} · 问答 {{ overview.records.chat }}
          </span>
        </div>
        <div class="usage-stat">
          <span class="usage-stat-label">薄弱章节</span>
          <strong class="usage-stat-value">{{ overview.weakChapterCount }}</strong>
          <span class="hint">未掌握考点 {{ overview.weakTagCount }} 个</span>
        </div>
        <div class="usage-stat">
          <span class="usage-stat-label">到期复习</span>
          <strong class="usage-stat-value">{{ overview.dueCount }}</strong>
          <span class="hint">个考点标签待复习</span>
        </div>
        <div class="usage-stat">
          <span class="usage-stat-label">进行中任务</span>
          <strong class="usage-stat-value">{{ overview.openTaskCount }}</strong>
          <span class="hint">已完成 {{ overview.doneTaskCount }} 个</span>
        </div>
        <div class="usage-stat">
          <span class="usage-stat-label">本周完成</span>
          <strong class="usage-stat-value">{{ overview.doneThisWeek }}</strong>
          <span class="hint">个复习任务</span>
        </div>
      </div>
      <p v-else class="hint">加载中…</p>

      <div v-if="overview" class="weekly-feedback">
        <p class="weekly-title">近 7 天反馈</p>
        <p class="weekly-line">
          刷题 {{ overview.weekly.quizAnswers }} 道，答对 {{ overview.weekly.quizCorrect }} 道，正确率
          <strong>{{ accuracyText(overview.weekly.accuracy) }}</strong>
          （{{ weeklyDeltaText }}）；知识问答 {{ overview.weekly.chatQuestions }} 次，资料分析
          {{ overview.weekly.analysisRecords }} 次。
        </p>
        <blockquote v-if="overview.latestCompletedTask" class="feedback-quote">
          <p class="feedback-quote-label">最近完成：{{ overview.latestCompletedTask.title }}</p>
          <p>{{ overview.latestCompletedTask.feedback || '已完成任务' }}</p>
          <p class="hint">完成时间：{{ formatTime(overview.latestCompletedTask.completedAt) }}</p>
        </blockquote>
      </div>
    </section>

    <section v-if="hasKb" class="card">
      <div class="section-header">
        <div>
          <h3>薄弱点识别</h3>
          <p class="hint">
            薄弱分 = 60% × 章节答错率 + 40% × 未掌握考点占比；≥50 为薄弱，≥20 为待巩固。
          </p>
        </div>
        <span class="hint">共 {{ weakChapters.length }} 个章节</span>
      </div>
      <p v-if="loading && !weakChapters.length" class="hint">加载中…</p>
      <p v-else-if="!weakChapters.length" class="hint">
        还没有薄弱章节。先去刷几道题或到问答里提问，答错和未掌握的考点会自动聚合到这里。
      </p>
      <div v-else class="weak-list">
        <article v-for="item in weakChapters" :key="`${item.subject}-${item.chapter}`" class="weak-item">
          <div class="weak-head">
            <div>
              <strong class="weak-title">{{ item.subject }} · {{ item.chapter }}</strong>
              <span class="hint">{{ item.knowledgeBaseName }}</span>
            </div>
            <span class="badge" :class="levelClass(item.level)">{{ levelLabel(item.level) }}</span>
            <span class="weak-score">{{ item.weakScore }} 分</span>
          </div>
          <div class="weak-score-bar" aria-hidden="true">
            <span :style="{ width: `${Math.min(100, Math.max(0, item.weakScore))}%` }"></span>
          </div>
          <p class="hint weak-meta">
            作答 {{ item.answered }} 题，答对 {{ item.correct }}，答错 {{ item.wrong }}，正确率
            {{ accuracyText(item.accuracy) }}；考点 {{ item.tagCount }} 个，未掌握
            {{ item.unmasteredCount }}，到期复习 {{ item.dueCount }}，已掌握 {{ item.masteredCount }}，重点考点
            {{ item.keyPointCount }} 个。
          </p>
          <div v-if="item.weakTags?.length" class="weak-tags">
            <span v-for="tag in item.weakTags" :key="tag.tag" class="weak-tag">
              {{ tag.tag }}
              <em>掌握度 {{ tag.mastery }}/5 · 错 {{ tag.wrongCount }} 次</em>
            </span>
          </div>
          <div class="weak-actions">
            <button
              class="ghost-button"
              type="button"
              :disabled="generating"
              @click="generateTasks(item.chapter, generateCount)"
            >
              {{ generating && generatingChapter === item.chapter ? '生成中…' : '生成该章节任务' }}
            </button>
            <RouterLink
              v-if="item.weakTags?.length"
              class="ghost-button"
              :to="practiceRoute({ subject: item.subject, tag: item.weakTags[0].tag, mode: 'wrong' })"
            >
              重练「{{ item.weakTags[0].tag }}」错题
            </RouterLink>
          </div>
        </article>
      </div>
    </section>

    <section v-if="hasKb" id="learning-tasks" class="card">
      <div class="section-header">
        <div>
          <h3>针对性复习任务</h3>
          <p class="hint">
            进行中 {{ tasks.openCount }} 个，已完成 {{ tasks.doneCount }} 个；练习任务答对目标题数自动完成，回看任务手动标记。
            同一考点若已有进行中的回看任务，需先完成它才会生成对应的练习任务。
          </p>
        </div>
        <button
          class="ghost-button"
          type="button"
          :disabled="generating"
          @click="generateTasks()"
        >
          {{ generating && !generatingChapter ? '生成中…' : '按全部薄弱点生成' }}
        </button>
      </div>

      <p v-if="!openTasks.length && !doneTasks.length" class="hint">
        还没有复习任务。点「生成复习任务」，系统会按未掌握的薄弱考点出题或安排回看；同一考点先完成回看任务后，才会生成练习任务。
      </p>

      <div v-if="openTasks.length" class="task-list">
        <article v-for="task in openTasks" :key="task.id" class="task-item">
          <div class="task-head">
            <span class="badge" :class="task.taskType === 'PRACTICE' ? 'badge-indexed' : 'badge-pending'">
              {{ task.taskType === 'PRACTICE' ? '练习' : '回看' }}
            </span>
            <strong class="task-title">{{ task.title }}</strong>
            <span class="badge badge-muted">进行中</span>
          </div>
          <p class="hint">{{ task.reason }}</p>
          <p v-if="task.chapterPath" class="hint">{{ task.chapterPath }}</p>
          <div class="task-progress">
            <div class="progress">
              <div
                class="progress-bar"
                :style="{ width: `${Math.min(100, Math.round((task.completedCount / Math.max(1, task.targetCount)) * 100))}%` }"
              ></div>
            </div>
            <span class="hint">
              {{ task.completedCount }} / {{ task.targetCount }} 道
              <template v-if="task.completedCount > 0">
                ，答对 {{ task.correctCount }} 道，正确率 {{ accuracyText(task.accuracy) }}
              </template>
            </span>
          </div>
          <div class="task-actions">
            <RouterLink
              v-if="task.taskType === 'PRACTICE'"
              class="primary-button"
              :to="practiceRoute({ subject: task.subject, tag: task.tag })"
            >
              开始专项练习
            </RouterLink>
            <button
              v-else
              class="primary-button"
              type="button"
              :disabled="completingId === task.id"
              @click="completeTask(task)"
            >
              {{ completingId === task.id ? '提交中…' : '标记已回看' }}
            </button>
            <span class="hint">创建于 {{ formatTime(task.createdAt) }}</span>
          </div>
        </article>
      </div>

      <div v-if="doneTasks.length" class="task-done-list">
        <p class="weekly-title">已完成任务与反馈</p>
        <article v-for="task in doneTasks" :key="task.id" class="task-done-item">
          <div class="task-head">
            <span class="badge" :class="task.taskType === 'PRACTICE' ? 'badge-indexed' : 'badge-pending'">
              {{ task.taskType === 'PRACTICE' ? '练习' : '回看' }}
            </span>
            <strong class="task-title">{{ task.title }}</strong>
            <span class="badge badge-muted">已完成</span>
            <span v-if="task.masteryBefore !== null && task.masteryAfter !== null" class="hint">
              掌握度 {{ task.masteryBefore }} → {{ task.masteryAfter }}
            </span>
          </div>
          <p class="task-feedback">{{ task.feedback || '已完成任务' }}</p>
          <p class="hint">
            {{ task.completedCount }} / {{ task.targetCount }} 道，答对 {{ task.correctCount }} 道，完成时间
            {{ formatTime(task.completedAt) }}
          </p>
        </article>
      </div>
    </section>

    <section v-if="hasKb" class="card">
      <div class="section-header">
        <div>
          <h3>统一学习记录</h3>
          <p class="hint">刷题、资料分析、知识问答三类记录合在一条时间线上，共 {{ records.total }} 条。</p>
        </div>
        <button class="ghost-button" type="button" :disabled="loading || loadingType" @click="refresh">
          刷新
        </button>
      </div>

      <div class="range-switch record-tabs" role="tablist">
        <button
          v-for="tab in RECORD_TABS"
          :key="tab.value"
          class="ghost-button"
          :class="{ active: recordType === tab.value }"
          type="button"
          role="tab"
          :aria-selected="recordType === tab.value"
          :disabled="loadingType"
          @click="setRecordType(tab.value)"
        >
          {{ tab.label }}（{{ recordCount(tab.value) }}）
        </button>
      </div>

      <p v-if="loading && !records.items.length" class="hint">加载中…</p>
      <p v-else-if="!records.items.length" class="hint">
        还没有学习记录。去问答提问、刷题作答或做资料分析，记录会自动汇总到这里。
      </p>
      <ul v-else class="record-list">
        <li v-for="item in records.items" :key="`${item.type}-${item.refId}`" class="record-item">
          <span
            class="badge"
            :class="{
              'badge-chunked': item.type === 'QUIZ',
              'badge-cached': item.type === 'ANALYSIS',
              'badge-indexed': item.type === 'CHAT',
            }"
          >
            {{ recordTypeLabel(item.type) }}
          </span>
          <div class="record-body">
            <p class="record-title">{{ item.title }}</p>
            <p class="hint">
              {{ item.knowledgeBaseName || '全部知识库' }}
              <template v-if="item.subject"> · {{ item.subject }}</template>
              <template v-if="item.chapter"> · {{ item.chapter }}</template>
              <template v-if="item.tag"> · {{ item.tag }}</template>
              · {{ formatTime(item.occurredAt) }}
            </p>
          </div>
          <span
            v-if="item.verdict"
            class="badge"
            :class="item.correct === true ? 'badge-indexed' : item.correct === false ? 'badge-failed' : 'badge-muted'"
          >
            {{ item.verdict }}
          </span>
        </li>
      </ul>
      <button
        v-if="hasMoreRecords"
        class="ghost-button record-more"
        type="button"
        :disabled="loadingMore"
        @click="loadMoreRecords"
      >
        {{ loadingMore ? '加载中…' : '加载更多' }}
      </button>
    </section>
  </main>
</template>

<style scoped>
.learning-toolbar {
  flex-direction: row;
  align-items: flex-end;
  flex-wrap: wrap;
}

.learning-toolbar .field {
  flex: 1;
  min-width: 160px;
}

.loop-steps {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 10px;
}

.loop-step {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-2);
}

.loop-step.done {
  border-color: var(--ok-border);
}

.loop-step.current {
  border-color: var(--accent);
  background: var(--accent-bg);
}

.loop-step-index {
  flex: none;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 700;
  border: 1px solid var(--border);
  color: var(--text);
}

.loop-step.done .loop-step-index {
  color: var(--ok);
  border-color: var(--ok-border);
}

.loop-step.current .loop-step-index {
  color: var(--accent);
  border-color: var(--accent);
}

.loop-step-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.next-action {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 14px;
  margin-bottom: 12px;
  border: 1px solid var(--accent-border);
  border-radius: 10px;
  background: var(--accent-bg);
}

.next-action-label {
  color: var(--text-h);
  font-weight: 600;
}

.learning-stats {
  margin-bottom: 14px;
}

.weekly-feedback {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.weekly-title {
  font-weight: 600;
  color: var(--text-h);
}

.weekly-line {
  color: var(--text);
  line-height: 1.7;
}

.feedback-quote {
  margin: 0;
  padding: 10px 12px;
  border-left: 3px solid var(--accent);
  border-radius: 0 8px 8px 0;
  background: var(--code-bg);
  line-height: 1.7;
}

.feedback-quote-label {
  font-weight: 600;
  color: var(--text-h);
  margin-bottom: 4px;
}

.weak-list,
.task-list,
.task-done-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.task-done-list {
  margin-top: 14px;
}

.weak-item,
.task-item,
.task-done-item {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 12px 14px;
  background: var(--surface-2);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.weak-head,
.task-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.weak-title,
.task-title {
  color: var(--text-h);
}

.weak-score {
  margin-left: auto;
  font-weight: 700;
  color: var(--text-h);
  font-variant-numeric: tabular-nums;
}

.weak-score-bar {
  height: 6px;
  border-radius: 3px;
  background: var(--border);
  overflow: hidden;
}

.weak-score-bar span {
  display: block;
  height: 100%;
  background: var(--danger);
  border-radius: 3px;
}

.weak-meta {
  line-height: 1.7;
}

.weak-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.weak-tag {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  padding: 4px 8px;
  border: 1px solid var(--border);
  border-radius: 999px;
  font-size: 12px;
  color: var(--text-h);
  background: var(--surface);
}

.weak-tag em {
  font-style: normal;
  color: var(--text-3);
}

.weak-actions,
.task-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.task-progress {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.task-progress .progress {
  flex: 1;
  min-width: 140px;
}

.task-feedback {
  color: var(--text-h);
  line-height: 1.7;
}

.record-tabs {
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.record-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.record-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-2);
}

.record-body {
  flex: 1;
  min-width: 0;
}

.record-title {
  color: var(--text-h);
  line-height: 1.6;
  word-break: break-word;
}

.record-more {
  margin-top: 12px;
}
</style>
