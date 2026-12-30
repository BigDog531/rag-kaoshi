<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import ChatMessageBubble from '../components/ChatMessageBubble.vue'
import { deleteSession, listMessages, listSessions, renameSession, streamChat } from '../api/chat'
import { errorMessage } from '../api/http'
import { listProfiles } from '../api/userLlm'
import { useKnowledgeBaseStore } from '../stores/knowledgeBase'
import { readStorage, writeStorage } from '../utils/storage'

const store = useKnowledgeBaseStore()
const { knowledgeBases, selectedKbId, loading: loadingKbs } = store

const sessions = ref([])
const sessionQuery = ref('')
const hasMoreSessions = ref(false)
const loadingMoreSessions = ref(false)
const editingSessionId = ref(null)
const editingTitle = ref('')
const renaming = ref(false)
const SESSION_PAGE_SIZE = 20
let searchTimer = null
let sessionRequestSeq = 0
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
  if (searchTimer) clearTimeout(searchTimer)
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

// 只盯「消息条数 / 最后一条的正文长度、messageId、引用数」这几个真正改变列表高度的信号：
// 流式追加每个 token 仍会滚到底，但引用高亮、展开引用列表等不再触发整棵 messages 树的深遍历。
watch(
  () => {
    const list = messages.value
    const last = list[list.length - 1]
    return [
      list.length,
      last?.content?.length ?? 0,
      last?.messageId ?? null,
      last?.citations?.length ?? 0,
    ]
  },
  async () => {
    await nextTick()
    scrollToBottom()
  },
)

/** 首次加载或刷新会话列表：重置到第一页，带当前搜索词。 */
async function refreshSessions() {
  if (!selectedKbId.value) {
    sessions.value = []
    hasMoreSessions.value = false
    return
  }
  const seq = ++sessionRequestSeq
  loadingSessions.value = true
  try {
    const page = await listSessions(selectedKbId.value, {
      limit: SESSION_PAGE_SIZE,
      offset: 0,
      q: sessionQuery.value,
    })
    if (seq !== sessionRequestSeq) return
    sessions.value = page
    hasMoreSessions.value = page.length === SESSION_PAGE_SIZE
  } catch (e) {
    if (seq === sessionRequestSeq) error.value = errorMessage(e, '加载会话列表失败')
  } finally {
    if (seq === sessionRequestSeq) loadingSessions.value = false
  }
}

/** 加载更多：按当前已加载数量作为 offset 追加下一页。 */
async function loadMoreSessions() {
  if (!selectedKbId.value || loadingMoreSessions.value || !hasMoreSessions.value) return
  const seq = sessionRequestSeq
  loadingMoreSessions.value = true
  try {
    const page = await listSessions(selectedKbId.value, {
      limit: SESSION_PAGE_SIZE,
      offset: sessions.value.length,
      q: sessionQuery.value,
    })
    if (seq !== sessionRequestSeq) return
    const existing = new Set(sessions.value.map((item) => item.sessionId))
    sessions.value = [...sessions.value, ...page.filter((item) => !existing.has(item.sessionId))]
    hasMoreSessions.value = page.length === SESSION_PAGE_SIZE
  } catch (e) {
    error.value = errorMessage(e, '加载更多会话失败')
  } finally {
    loadingMoreSessions.value = false
  }
}

/** 搜索框输入：300ms 防抖后按标题 + 消息内容重新查第一页。 */
function onSessionSearchInput() {
  if (searchTimer) clearTimeout(searchTimer)
  searchTimer = setTimeout(() => {
    searchTimer = null
    refreshSessions()
  }, 300)
}

function submitSessionSearch() {
  if (searchTimer) {
    clearTimeout(searchTimer)
    searchTimer = null
  }
  refreshSessions()
}

function clearSessionSearch() {
  sessionQuery.value = ''
  submitSessionSearch()
}

function startRename(item) {
  if (sending.value || renaming.value) return
  editingSessionId.value = item.sessionId
  editingTitle.value = item.title
}

function cancelRename() {
  editingSessionId.value = null
  editingTitle.value = ''
}

async function saveRename(item) {
  if (renaming.value) return
  const title = editingTitle.value.trim()
  if (!title) {
    error.value = '会话标题不能为空'
    return
  }
  if (title.length > 100) {
    error.value = '会话标题最多 100 字'
    return
  }
  error.value = ''
  renaming.value = true
  try {
    const updated = await renameSession(item.sessionId, title)
    sessions.value = sessions.value.map((row) =>
      row.sessionId === item.sessionId ? { ...row, ...updated } : row,
    )
    cancelRename()
  } catch (e) {
    error.value = errorMessage(e, '重命名会话失败')
  } finally {
    renaming.value = false
  }
}

function formatSessionTime(value) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return date.toLocaleString('zh-CN', { hour12: false })
}

/** 刷新页面/切知识库后回到上次打开的会话；会话已不存在则回到新会话。 */
function restoreLastSession() {
  const saved = readStoredSession()
  if (!saved) return
  if (!sessions.value.some((item) => String(item.sessionId) === saved)) {
    // 列表只加载了第一页：还有更多时先尝试打开，确实 404 再由 openSession 兜底。
    if (!hasMoreSessions.value) {
      forgetStoredSession()
      return
    }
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
    if (e?.status === 404) forgetStoredSession()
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
        if (typeof payload.grounded === 'boolean') {
          reply.grounded = payload.grounded
          // 后端回答后校验把「检索命中但模型自述未覆盖」降级为未命中时，引用同步清空
          if (!payload.grounded) reply.citations = []
        }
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

      <div class="session-search">
        <input
          v-model="sessionQuery"
          type="search"
          maxlength="100"
          placeholder="搜索会话标题或消息内容"
          aria-label="搜索会话"
          @input="onSessionSearchInput"
          @keyup.enter="submitSessionSearch"
        />
        <button
          v-if="sessionQuery"
          class="ghost-button"
          type="button"
          title="清除搜索"
          @click="clearSessionSearch"
        >
          清除
        </button>
      </div>

      <p v-if="loadingSessions" class="hint">加载中…</p>
      <p v-else-if="sessions.length === 0 && sessionQuery.trim()" class="hint">
        没有匹配「{{ sessionQuery.trim() }}」的会话。
      </p>
      <p v-else-if="sessions.length === 0" class="hint">还没有会话，直接提问即可开始。</p>
      <ul v-else class="session-list">
        <li v-for="item in sessions" :key="item.sessionId" class="session-row">
          <template v-if="editingSessionId === item.sessionId">
            <div class="session-rename">
              <input
                v-model="editingTitle"
                type="text"
                maxlength="100"
                aria-label="会话标题"
                @keyup.enter="saveRename(item)"
                @keyup.esc="cancelRename"
              />
              <div class="session-rename-actions">
                <button
                  class="ghost-button"
                  type="button"
                  :disabled="renaming"
                  @click="saveRename(item)"
                >
                  {{ renaming ? '保存中…' : '保存' }}
                </button>
                <button
                  class="ghost-button"
                  type="button"
                  :disabled="renaming"
                  @click="cancelRename"
                >
                  取消
                </button>
              </div>
            </div>
          </template>
          <template v-else>
            <button
              class="session-item"
              :class="{ active: activeSessionId === item.sessionId }"
              @click="openSession(item.sessionId)"
            >
              <span class="session-title">{{ item.title }}</span>
              <span class="session-meta">
                {{ item.messageCount }} 条消息 · 最近更新 {{ formatSessionTime(item.updatedAt || item.createdAt) }}
              </span>
            </button>
            <div class="session-actions">
              <button
                class="session-rename-button"
                title="重命名这个会话"
                :disabled="sending"
                @click.stop="startRename(item)"
              >
                重命名
              </button>
              <button
                class="session-delete"
                title="删除这个会话"
                :disabled="sending"
                @click.stop="removeSession(item)"
              >
                删除
              </button>
            </div>
          </template>
        </li>
      </ul>
      <button
        v-if="hasMoreSessions && !loadingSessions"
        class="ghost-button session-load-more"
        type="button"
        :disabled="loadingMoreSessions"
        @click="loadMoreSessions"
      >
        {{ loadingMoreSessions ? '加载中…' : '加载更多会话' }}
      </button>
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

        <ChatMessageBubble
          v-for="(msg, i) in messages"
          :key="msg.messageId ?? `idx-${i}`"
          :msg="msg"
          :index="i"
          :note-index="activeNoteIndex"
          :active-citation-index="activeCitationMessageIdx"
          :note-source="marginNotesMessage === msg"
          @focus-citation="focusCitation"
          @toggle-citations="toggleCitations"
        />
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
