import { computed, ref, watch } from 'vue'
import { errorMessage } from '../api/http'
import { listKnowledgeBases } from '../api/knowledgeBases'

const SELECTED_KEY = 'kaoyan-rag-selected-kb'

const knowledgeBases = ref([])
const selectedKbId = ref(readSelected())
const loading = ref(false)
const loaded = ref(false)
const error = ref('')

// 任何来源的切换（下拉框 v-model / 建库后程序切换）都同步到 localStorage
watch(selectedKbId, persistSelection)

const selectedKb = computed(
  () => knowledgeBases.value.find((kb) => String(kb.id) === selectedKbId.value) ?? null,
)

/** 知识库列表很小，全局只拉一次；建库成功后可传 force 刷新。 */
async function load(force = false) {
  if (loading.value) return
  if (loaded.value && !force) return
  loading.value = true
  error.value = ''
  try {
    knowledgeBases.value = await listKnowledgeBases()
    if (!knowledgeBases.value.some((kb) => String(kb.id) === selectedKbId.value)) {
      selectedKbId.value = knowledgeBases.value.length
        ? String(knowledgeBases.value[0].id)
        : ''
    }
    persistSelection()
    loaded.value = true
  } catch (e) {
    error.value = errorMessage(e, '加载知识库失败')
  } finally {
    loading.value = false
  }
}

function select(kbId) {
  selectedKbId.value = kbId === null || kbId === undefined ? '' : String(kbId)
  persistSelection()
}

/** 退出登录时清空：换账号后不能沿用上一个用户的知识库和选中项。 */
function reset() {
  knowledgeBases.value = []
  selectedKbId.value = ''
  loading.value = false
  loaded.value = false
  error.value = ''
  try {
    localStorage.removeItem(SELECTED_KEY)
  } catch {
    // localStorage 不可用时只影响下次默认选中
  }
}

function readSelected() {
  try {
    return localStorage.getItem(SELECTED_KEY) ?? ''
  } catch {
    return ''
  }
}

function persistSelection() {
  try {
    if (selectedKbId.value) localStorage.setItem(SELECTED_KEY, selectedKbId.value)
    else localStorage.removeItem(SELECTED_KEY)
  } catch {
    // localStorage 不可用时只影响下次默认选中，不影响当前页面
  }
}

export function useKnowledgeBaseStore() {
  return {
    knowledgeBases,
    selectedKbId,
    selectedKb,
    loading,
    loaded,
    error,
    load,
    select,
    reset,
  }
}
