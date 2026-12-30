<script setup>
import { computed } from 'vue'

// 单条消息气泡：把 [n] 引用拆分结果按消息内容缓存成 computed。
// 父组件因流式输出 / 引用高亮 / 侧栏开关而重渲染时，没变化的消息不重跑正则拆分。
const props = defineProps({
  msg: { type: Object, required: true },
  index: { type: Number, required: true },
  noteIndex: { type: Number, default: null },
  activeCitationIndex: { type: Number, default: null },
  noteSource: { type: Boolean, default: false },
})

const emit = defineEmits(['focus-citation', 'toggle-citations'])

const parts = computed(() => splitCitations(props.msg.content))

function isActive(part) {
  return (
    props.noteIndex !== null &&
    props.noteIndex === part.index &&
    (props.activeCitationIndex === props.index || props.noteSource)
  )
}

/** 纯文本渲染 + 保留换行；把 [n] 拆成可点击的引用标记，不用 v-html。 */
function splitCitations(text) {
  const value = text ?? ''
  const result = []
  const pattern = /\[(\d{1,2})\]/g
  let lastIndex = 0
  let match
  while ((match = pattern.exec(value)) !== null) {
    if (match.index > lastIndex) {
      result.push({ text: value.slice(lastIndex, match.index) })
    }
    result.push({ text: match[0], index: Number(match[1]) })
    lastIndex = match.index + match[0].length
  }
  if (lastIndex < value.length) {
    result.push({ text: value.slice(lastIndex) })
  }
  return result
}
</script>

<template>
  <article class="bubble" :class="msg.role">
    <div class="bubble-role">
      {{ msg.role === 'user' ? '我' : '助手' }}
      <span v-if="msg.cached" class="badge badge-cached">缓存命中 · 0 token</span>
    </div>
    <p class="bubble-text">
      <template v-for="(part, j) in parts" :key="j">
        <span
          v-if="part.index"
          class="cite-ref"
          :class="{ active: isActive(part) }"
          @click="emit('focus-citation', index, part.index)"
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
      v-if="msg.role === 'assistant' && msg.citations?.length"
      class="cite-toggle"
      @click="emit('toggle-citations', msg)"
    >
      {{ msg.showCitations ? '收起引用' : `引用（${msg.citations.length}）` }}
    </button>

    <ul v-if="msg.showCitations && msg.citations?.length" class="citation-list">
      <li v-for="citation in msg.citations" :key="citation.chunkId">
        <span class="cite-index">[{{ citation.index }}]</span>
        <span class="cite-file">{{ citation.fileName }}</span>
        <span class="cite-score">相似度 {{ citation.score }}</span>
        <p class="cite-text">{{ citation.text }}</p>
      </li>
    </ul>
  </article>
</template>