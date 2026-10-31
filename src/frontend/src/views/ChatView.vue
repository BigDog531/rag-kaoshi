<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { listMessages, listSessions, streamChat } from '../api/chat'
import { errorMessage } from '../api/http'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading: loadingKbs } = store

const sessions = ref([])
const loadingSessions = ref(false)
const activeSessionId = ref(null)
const messages = ref([])
const loadingMessages = ref(false)
const input = ref('')
const sending = ref(false)
const error = ref('')
const listRef = ref(null)

let controller = null

const canSend = computed(
  () => !!selectedKbId.value && input.value.trim().length > 0 && !sending.value,
)
const sessionKey = computed(() => `kaoyan-rag-last-session-${selectedKbId.value}`)
const selectedKbName = computed(() => store.selectedKb.value?.name ?? '')

onMounted(async () => {
  await store.load()
  await refreshSessions()
  restoreLastSession()
})

onBeforeUnmount(() => {
  controller?.abort()
})

watch(selectedKbId, async () => {
  controller?.abort()
  activeSessionId.value = null
  messages.value = []
  error.value = ''
  await refreshSessions()
  restoreLastSession()
})

watch(
  messages,
  async () => {
    await nextTick()
    scrollToBottom()
  },
  { deep: true },
)

async function refreshSessions() {
  if (!selectedKbId.value) {
    sessions.value = []
    return
  }
  loadingSessions.value = true
  try {
    sessions.value = await listSessions(selectedKbId.value)
  } catch (e) {
    error.value = errorMessage(e, '加载会话列表失败')
  } finally {
    loadingSessions.value = false
  }
}

/** 刷新页面/切知识库后回到上次打开的会话；会话已不存在则回到新会话。 */
function restoreLastSession() {
  const saved = readStoredSession()
  if (!saved) return
  if (!sessions.value.some((item) => String(item.sessionId) === saved)) {
    forgetStoredSession()
    return
  }
  openSession(Number(saved))
}

async function openSession(sessionId) {
  if (sending.value) return
  error.value = ''
  activeSessionId.value = sessionId
  storeSession(sessionId)
  loadingMessages.value = true
  try {
    const history = await listMessages(sessionId)
    messages.value = history.map((item) => ({
      messageId: item.messageId,
      role: item.role === 'USER' ? 'user' : 'assistant',
      content: item.content,
      citations: item.citations ?? [],
      grounded: (item.citations ?? []).length > 0,
      streaming: false,
      stopped: false,
      showCitations: false,
      error: '',
    }))
  } catch (e) {
    error.value = errorMessage(e, '加载历史消息失败')
  } finally {
    loadingMessages.value = false
  }
}

function startNewSession() {
  if (sending.value) return
  activeSessionId.value = null
  messages.value = []
  error.value = ''
  forgetStoredSession()
}

async function send() {
  const question = input.value.trim()
  if (!canSend.value) return

  error.value = ''
  sending.value = true
  input.value = ''

  messages.value.push({
    messageId: null,
    role: 'user',
    content: question,
    citations: [],
    grounded: true,
    streaming: false,
    stopped: false,
    showCitations: false,
    error: '',
  })
  messages.value.push({
    messageId: null,
    role: 'assistant',
    content: '',
    citations: [],
    grounded: null,
    streaming: true,
    stopped: false,
    showCitations: false,
    error: '',
  })
  const reply = messages.value[messages.value.length - 1]

  controller = new AbortController()
  try {
    await streamChat({
      kbId: selectedKbId.value,
      question,
      sessionId: activeSessionId.value,
      signal: controller.signal,
      onCitations: (payload) => {
        reply.citations = payload.citations ?? []
        reply.grounded = payload.grounded
        if (payload.sessionId) rememberSession(payload.sessionId)
      },
      onDelta: (text) => {
        reply.content += text
      },
      onDone: (payload) => {
        // done 里的 answer 是后端清理编号后的全文，用来兜底对齐（流式追加可能有微小差异）
        if (payload.answer) reply.content = payload.answer
        if (typeof payload.grounded === 'boolean') reply.grounded = payload.grounded
        reply.messageId = payload.messageId
        if (payload.sessionId) rememberSession(payload.sessionId)
      },
    })
  } catch (e) {
    if (e.name === 'AbortError') {
      reply.stopped = true
    } else {
      reply.error = e.message || '问答失败'
    }
  } finally {
    reply.streaming = false
    sending.value = false
    controller = null
    await refreshSessions()
  }
}

function stop() {
  controller?.abort()
}

function onKeydown(event) {
  // 中文输入法组词中的 Enter 不能当作发送
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    send()
  }
}

/** 纯文本渲染 + 保留换行；把 [n] 拆成可点击的引用标记，不用 v-html。 */
function splitCitations(text) {
  const value = text ?? ''
  const parts = []
  const pattern = /\[(\d{1,2})\]/g
  let lastIndex = 0
  let match
  while ((match = pattern.exec(value)) !== null) {
    if (match.index > lastIndex) {
      parts.push({ text: value.slice(lastIndex, match.index) })
    }
    parts.push({ text: match[0], index: Number(match[1]) })
    lastIndex = match.index + match[0].length
  }
  if (lastIndex < value.length) {
    parts.push({ text: value.slice(lastIndex) })
  }
  return parts
}

function toggleCitations(message) {
  message.showCitations = !message.showCitations
}

function rememberSession(sessionId) {
  activeSessionId.value = sessionId
  storeSession(sessionId)
}

function storeSession(sessionId) {
  try {
    localStorage.setItem(sessionKey.value, String(sessionId))
  } catch {
    // localStorage 不可用时仅影响刷新恢复
  }
}

function readStoredSession() {
  try {
    return localStorage.getItem(sessionKey.value)
  } catch {
    return null
  }
}

function forgetStoredSession() {
  try {
    localStorage.removeItem(sessionKey.value)
  } catch {
    // 同上
  }
}

function scrollToBottom() {
  if (listRef.value) {
    listRef.value.scrollTop = listRef.value.scrollHeight
  }
}
</script>

<template>
  <main class="chat-page">
    <aside class="chat-sidebar">
      <label class="field">
        <span class="field-label">知识库</span>
        <select v-model="selectedKbId" :disabled="loadingKbs || sending">
          <option v-if="loadingKbs" value="">加载中…</option>
          <option v-for="kb in knowledgeBases" :key="kb.id" :value="String(kb.id)">
            {{ kb.name }}
          </option>
        </select>
      </label>

      <div class="section-header">
        <h3>会话</h3>
        <button class="ghost-button" :disabled="sending" @click="startNewSession">新会话</button>
      </div>

      <p v-if="loadingSessions" class="hint">加载中…</p>
      <p v-else-if="sessions.length === 0" class="hint">还没有会话，直接提问即可开始。</p>
      <ul v-else class="session-list">
        <li v-for="item in sessions" :key="item.sessionId">
          <button
            class="session-item"
            :class="{ active: activeSessionId === item.sessionId }"
            @click="openSession(item.sessionId)"
          >
            <span class="session-title">{{ item.title }}</span>
            <span class="session-meta">{{ item.messageCount }} 条消息</span>
          </button>
        </li>
      </ul>
    </aside>

    <section class="chat-main">
      <header class="chat-head">
        <div>
          <h2>{{ selectedKbName || '知识库问答' }}</h2>
          <p class="hint">
            {{ activeSessionId ? '当前会话（可继续追问，会带最近几轮上下文）' : '新会话：首次提问后自动创建' }}
          </p>
        </div>
        <span v-if="sending" class="badge badge-parsing">回答生成中…</span>
      </header>

      <div ref="listRef" class="message-list">
        <p v-if="loadingMessages" class="hint">加载历史消息…</p>
        <p v-else-if="messages.length === 0" class="empty-chat">
          选一个知识库，输入问题开始。回答会标注引用出处；资料没覆盖时会明确提示。
        </p>

        <article
          v-for="(msg, i) in messages"
          :key="msg.messageId ?? `idx-${i}`"
          class="bubble"
          :class="msg.role"
        >
          <div class="bubble-role">{{ msg.role === 'user' ? '我' : '助手' }}</div>
          <p class="bubble-text">
            <template v-for="(part, j) in splitCitations(msg.content)" :key="j">
              <span
                v-if="part.index"
                class="cite-ref"
                :class="{ active: msg.showCitations }"
                @click="toggleCitations(msg)"
                >{{ part.text }}</span
              >
              <span v-else>{{ part.text }}</span>
            </template>
            <span v-if="msg.streaming" class="caret"></span>
          </p>

          <p v-if="msg.stopped" class="bubble-note">已停止生成，以上为部分回答。</p>
          <p v-if="msg.error" class="bubble-error">{{ msg.error }}</p>
          <p v-if="msg.grounded === false && !msg.streaming" class="bubble-note warn">
            未命中知识库，以上回答来自模型通用知识。
          </p>

          <button
            v-if="msg.role === 'assistant' && msg.citations.length"
            class="cite-toggle"
            @click="toggleCitations(msg)"
          >
            {{ msg.showCitations ? '收起引用' : `引用（${msg.citations.length}）` }}
          </button>

          <ul v-if="msg.showCitations && msg.citations.length" class="citation-list">
            <li v-for="citation in msg.citations" :key="citation.chunkId">
              <span class="cite-index">[{{ citation.index }}]</span>
              <span class="cite-file">{{ citation.fileName }}</span>
              <span class="cite-score">相似度 {{ citation.score }}</span>
              <p class="cite-text">{{ citation.text }}</p>
            </li>
          </ul>
        </article>
      </div>

      <footer class="composer">
        <textarea
          v-model="input"
          rows="3"
          placeholder="输入问题，Enter 发送，Shift+Enter 换行"
          :disabled="sending"
          @keydown="onKeydown"
        ></textarea>
        <div class="composer-actions">
          <button v-if="sending" class="ghost-button" @click="stop">停止</button>
          <button class="primary-button" :disabled="!canSend" @click="send">
            {{ sending ? '生成中…' : '发送' }}
          </button>
        </div>
        <p v-if="error" class="message error">{{ error }}</p>
      </footer>
    </section>
  </main>
</template>
