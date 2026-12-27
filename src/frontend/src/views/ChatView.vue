<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import { deleteSession, listMessages, listSessions, streamChat } from '../api/chat'
import { errorMessage } from '../api/http'
import { listProfiles } from '../api/userLlm'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'
import { readStorage, writeStorage } from '../utils/storage'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading: loadingKbs } = store

const sessions = ref([])
const profiles = ref([])
const loadingProfiles = ref(false)
const modelProfileId = ref('')
const loadingSessions = ref(false)
const activeSessionId = ref(null)
const messages = ref([])
const loadingMessages = ref(false)
const input = ref('')
const sending = ref(false)
const error = ref('')
// 没配 Key 时后端在流开始前返回 400，这里转成可点击的「去设置」提示
const settingsHint = ref(false)
const listRef = ref(null)
const activeNoteIndex = ref(null)
const activeCitationMessageIdx = ref(null)

let controller = null

const marginNotesMessage = computed(() => {
  if (
    activeCitationMessageIdx.value !== null &&
    messages.value[activeCitationMessageIdx.value]?.citations?.length
  ) {
    return messages.value[activeCitationMessageIdx.value]
  }
  for (let i = messages.value.length - 1; i >= 0; i--) {
    const m = messages.value[i]
    if (m.role === 'assistant' && m.citations?.length) return m
  }
  return null
})

const marginCitations = computed(() => marginNotesMessage.value?.citations ?? [])

function focusCitation(msgIndex, citeIndex) {
  activeCitationMessageIdx.value = msgIndex
  activeNoteIndex.value = citeIndex
  const msg = messages.value[msgIndex]
  if (msg && window.matchMedia?.('(max-width: 1199px)').matches) {
    msg.showCitations = !msg.showCitations
  }
}

const ASIDE_KEY = 'kaoyan-chat-aside-open'
const asideOpen = ref(readAsideOpen())
const asideTitle = computed(() => (asideOpen.value ? '收起侧栏' : '展开侧栏'))

function readAsideOpen() {
  // 移动端首屏优先保证对话区高度，侧栏默认收起，仍可用顶部按钮展开
  if (window.matchMedia?.('(max-width: 900px)').matches) return false
  return readStorage(ASIDE_KEY) !== '0'
}

function toggleAside() {
  asideOpen.value = !asideOpen.value
  writeStorage(ASIDE_KEY, asideOpen.value ? '1' : '0')
}

const canSend = computed(
  () => !!selectedKbId.value && input.value.trim().length > 0 && !sending.value,
)
const sessionKey = computed(() => `kaoyan-rag-last-session-${selectedKbId.value}`)
const selectedKbName = computed(() => store.selectedKb.value?.name ?? '')
const profileKey = 'kaoyan-rag-model-profile'

onMounted(async () => {
  await store.load()
  await loadProfiles()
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
  settingsHint.value = false
  await refreshSessions()
  restoreLastSession()
})

watch(modelProfileId, (value) => {
  writeStorage(profileKey, value)
})

/** 模型档案：刷新页面后尽量恢复上次选择；已删除则回落到默认档案。 */
async function loadProfiles() {
  loadingProfiles.value = true
  try {
    profiles.value = await listProfiles()
    const saved = readStoredProfile()
    const exists = profiles.value.some((item) => String(item.id) === saved)
    if (exists) {
      modelProfileId.value = saved
      return
    }
    const fallback = profiles.value.find((item) => item.isDefault) ?? profiles.value[0]
    modelProfileId.value = fallback ? String(fallback.id) : ''
  } catch (e) {
    error.value = errorMessage(e, '加载模型档案失败')
  } finally {
    loadingProfiles.value = false
  }
}

function readStoredProfile() {
  return readStorage(profileKey) ?? ''
}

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
    // 提问本身没有引用，grounded 留空，避免历史里每条提问都挂“未命中知识库”；
    // 生成失败的消息后端以 error=true 落库，正文换成错误提示、不参与命中判断。
    messages.value = history.map((item) => ({
      messageId: item.messageId,
      role: item.role === 'USER' ? 'user' : 'assistant',
      content: item.error ? '' : item.content,
      citations: item.citations ?? [],
      grounded:
        item.role === 'USER' || item.error ? null : (item.citations ?? []).length > 0,
      streaming: false,
      stopped: false,
      showCitations: false,
      cached: false,
      error: item.error ? item.content : '',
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

/** 删除会话：删当前会话时直接回到空白新会话，避免残留已不存在的历史。 */
async function removeSession(item) {
  if (sending.value) return
  const ok = window.confirm(
    `确认删除会话「${item.title}」？\n\n该会话的全部消息会一并删除，且无法恢复。`,
  )
  if (!ok) return
  error.value = ''
  try {
    await deleteSession(item.sessionId)
    if (activeSessionId.value === item.sessionId) {
      startNewSession()
    }
    await refreshSessions()
  } catch (e) {
    error.value = errorMessage(e, '删除会话失败')
  }
}

async function send() {
  const question = input.value.trim()
  if (!canSend.value) return

  error.value = ''
  settingsHint.value = false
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
    cached: false,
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
    cached: false,
    error: '',
  })
  const reply = messages.value[messages.value.length - 1]

  controller = new AbortController()
  try {
    await streamChat({
      kbId: selectedKbId.value,
      question,
      sessionId: activeSessionId.value,
      modelProfileId: modelProfileId.value ? Number(modelProfileId.value) : null,
      signal: controller.signal,
      onCitations: (payload) => {
        reply.citations = payload.citations ?? []
        reply.grounded = payload.grounded
        reply.cached = payload.cached === true
        if (payload.sessionId) rememberSession(payload.sessionId)
      },
      onDelta: (text) => {
        reply.content += text
      },
      onDone: (payload) => {
        // done 里的 answer 是后端清理编号后的全文，用来兜底对齐（流式追加可能有微小差异）
        if (payload.answer) reply.content = payload.answer
        if (typeof payload.grounded === 'boolean') reply.grounded = payload.grounded
        if (typeof payload.cached === 'boolean') reply.cached = payload.cached
        reply.messageId = payload.messageId
        if (payload.sessionId) rememberSession(payload.sessionId)
      },
    })
  } catch (e) {
    if (e.name === 'AbortError') {
      reply.stopped = true
    } else {
      reply.error = e.message || '问答失败'
      // 400 + 提示没配 Key：给出可点击入口，而不是只丢一句错误
      if (e.status === 400 && /API\s*Key|API 设置/.test(reply.error)) {
        settingsHint.value = true
      }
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
  writeStorage(sessionKey.value, sessionId)
}

function readStoredSession() {
  return readStorage(sessionKey.value)
}

function forgetStoredSession() {
  writeStorage(sessionKey.value, null)
}

function scrollToBottom() {
  if (listRef.value) {
    listRef.value.scrollTop = listRef.value.scrollHeight
  }
}
</script>

<template>
  <main class="chat-page" :class="{ 'aside-collapsed': !asideOpen }">
    <aside id="chat-sidebar" class="chat-sidebar" aria-label="会话与检索设置">
      <label class="field">
        <span class="field-label">模型</span>
        <select v-model="modelProfileId" :disabled="loadingProfiles || sending">
          <option v-if="loadingProfiles" value="">加载中…</option>
          <option v-for="item in profiles" :key="item.id" :value="String(item.id)">
            {{ item.name }}{{ item.isDefault ? '（默认）' : '' }}
          </option>
        </select>
      </label>
      <p v-if="!loadingProfiles && profiles.length === 0" class="hint">
        还没有模型档案，<RouterLink to="/settings" class="link-button">去「API 设置」添加</RouterLink>。
      </p>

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
        <li v-for="item in sessions" :key="item.sessionId" class="session-row">
          <button
            class="session-item"
            :class="{ active: activeSessionId === item.sessionId }"
            @click="openSession(item.sessionId)"
          >
            <span class="session-title">{{ item.title }}</span>
            <span class="session-meta">{{ item.messageCount }} 条消息</span>
          </button>
          <button
            class="session-delete"
            title="删除这个会话"
            :disabled="sending"
            @click.stop="removeSession(item)"
          >
            删除
          </button>
        </li>
      </ul>
    </aside>

    <section class="chat-main">
      <header class="chat-head">
        <div class="chat-head-main">
          <h2>{{ selectedKbName || '知识库问答' }}</h2>
          <p class="hint">
            {{ activeSessionId ? '当前会话（可继续追问，会带最近几轮上下文）' : '新会话：首次提问后自动创建' }}
          </p>
        </div>
        <div class="chat-head-actions">
          <span v-if="sending" class="badge badge-parsing">回答生成中…</span>
          <button
            class="icon-button"
            :aria-expanded="asideOpen"
            aria-controls="chat-sidebar"
            :title="asideTitle"
            :aria-label="asideTitle"
            @click="toggleAside"
          >
            <AppIcon name="panel-left" />
          </button>
        </div>
      </header>

      <div v-if="settingsHint" class="message error settings-hint">
        <span>还没有配置你自己的大模型 API Key，暂时无法问答。</span>
        <RouterLink to="/settings" class="link-button">去「API 设置」</RouterLink>
      </div>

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
          <div class="bubble-role">
            {{ msg.role === 'user' ? '我' : '助手' }}
            <span v-if="msg.cached" class="badge badge-cached">缓存命中 · 0 token</span>
          </div>
          <p class="bubble-text">
            <template v-for="(part, j) in splitCitations(msg.content)" :key="j">
              <span
                v-if="part.index"
                class="cite-ref"
                :class="{ active: activeNoteIndex === part.index && (activeCitationMessageIdx === i || marginNotesMessage === msg) }"
                @click="focusCitation(i, part.index)"
                >{{ part.text }}</span
              >
              <span v-else>{{ part.text }}</span>
            </template>
            <span v-if="msg.streaming" class="caret"></span>
          </p>

          <p v-if="msg.stopped" class="bubble-note">已停止生成，以上为部分回答。</p>
          <p v-if="msg.error" class="bubble-error">{{ msg.error }}</p>
          <p
            v-if="msg.role === 'assistant' && msg.grounded === false && !msg.streaming"
            class="bubble-note warn"
          >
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

    <aside class="margin-notes" aria-label="原文批注">
      <div class="notes-header">
        <h3>原文批注{{ marginCitations.length ? ` · ${marginCitations.length} 条` : '' }}</h3>
        <span class="notes-tag">溯源</span>
      </div>

      <p v-if="!marginCitations.length" class="notes-empty">
        提问后，命中的知识库原文片段会作为边栏批注展示在此处，方便对照精读。
      </p>

      <article
        v-for="citation in marginCitations"
        :key="citation.chunkId"
        class="note-card"
        :class="{ active: activeNoteIndex === citation.index }"
        @click="activeNoteIndex = citation.index"
      >
        <div class="note-top">
          <span class="note-num">[{{ citation.index }}]</span>
          <span class="note-score">cos {{ Number(citation.score).toFixed(3) }}</span>
        </div>
        <div class="note-path">{{ citation.fileName }}</div>
        <p class="note-excerpt">{{ citation.text }}</p>
      </article>
    </aside>
  </main>
</template>
