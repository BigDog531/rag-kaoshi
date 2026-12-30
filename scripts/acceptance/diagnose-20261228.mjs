/** 针对阶段 B 5 个疑点的最小复现诊断（跑完清理临时库）。 */
import { resolve } from 'node:path'
import { Client, FIXTURES, OUT_DIR, readAdminPassword, sql, cleanupKnowledgeBase } from './common.mjs'

const STAMP = new Date().toISOString().replace(/[-:T.Z]/g, '').slice(0, 14)
const client = new Client()
let kbId = null
try {
  await client.login(readAdminPassword())
  const kb = await client.post('/api/knowledge-bases', { name: `诊断-${STAMP}` })
  kbId = kb.data?.id
  await client.upload(kbId, resolve(FIXTURES, '408-操作系统-进程与线程-模拟.md'))

  const q = '量子计算中的 Shor 算法时间复杂度是多少？'
  const search = await client.post(`/api/knowledge-bases/${kbId}/search`, { query: q, topK: 8 })
  console.log('=== 不相关提问的检索结果 ===')
  console.log((search.data || []).map((r) => `${r.score.toFixed(4)} | ${r.fileName} | ${r.text.slice(0, 70).replace(/\n/g, ' ')}`).join('\n'))

  const chat = await client.post(`/api/knowledge-bases/${kbId}/chat`, { question: q })
  console.log('=== 不相关提问的问答 ===')
  console.log('grounded=', chat.data?.grounded, 'citations=', chat.data?.citations?.map((c) => c.score?.toFixed?.(4)))
  console.log('answer=', (chat.data?.answer || '').slice(0, 400))

  const split1 = await client.post('/api/analysis/split', {
    text: '进程是什么\n进程（Process）是程序的一次执行，是资源分配的基本单位。\n我的作答：进程是静态的指令集合。',
  })
  console.log('=== MARKERS 拆分 ===', JSON.stringify(split1.data))
  const split2 = await client.post('/api/analysis/split', {
    text: '进程是什么\n进程（Process）是程序的一次执行，是资源分配的基本单位。\n\n我的作答：进程是静态的指令集合。',
  })
  console.log('=== 空行分段拆分 ===', JSON.stringify(split2.data))

  const analysis = await client.post('/api/analysis', {
    knowledgeBaseId: kbId,
    question: '进程和线程的主要区别是什么？',
    externalAnswer: '进程和线程完全一样，线程拥有独立的地址空间，进程不能包含多个线程，线程是资源分配的基本单位，进程只是程序文件。',
    userAnswer: '进程是资源分配的基本单位，线程是调度的基本单位。',
  })
  const aid = analysis.data?.analysisId
  console.log('=== 分析结果 ===', JSON.stringify({ status: analysis.status, verdict: analysis.data?.verdict, items: analysis.data?.items?.map((i) => ({ index: i.index, verdict: i.verdict, tag: i.tag, claim: i.claim?.slice(0, 40) })) }, null, 2))
  const errIndexes = (analysis.data?.items || []).filter((i) => i.verdict === 'ERROR').map((i) => i.index)
  const confirm = await client.post(`/api/analysis/${aid}/confirm`, { itemIndexes: errIndexes })
  console.log('=== 确认结果 ===', confirm.status, JSON.stringify(confirm.data))
  const detail = await client.get(`/api/analysis/${aid}`)
  console.log('=== 详情 confirmedItems ===', JSON.stringify(detail.data?.confirmedItems))

  // CSV 导出表头
  const ds = await client.post('/api/eval/datasets', {
    name: `诊断集-${STAMP}`, knowledgeBaseId: kbId,
    cases: [{ question: '死锁的四个必要条件是什么？', referenceAnswer: '互斥、请求和保持、不剥夺、环路等待', chapter: '进程与线程' }],
  })
  const profiles = await client.get('/api/llm/models')
  const def = profiles.data.find((p) => p.isDefault)
  const run = await client.post('/api/eval/runs', { datasetId: ds.data?.id, profileIds: [def.id] })
  let r
  for (let i = 0; i < 40; i++) {
    r = await client.get(`/api/eval/runs/${run.data?.id}`)
    if (r.data?.status !== 'RUNNING') break
    await new Promise((res) => setTimeout(res, 1000))
  }
  const csv = await client.request('GET', `/api/eval/runs/${run.data?.id}/export`)
  console.log('=== CSV 前两行 ===', csv.text?.split(/\r?\n/).slice(0, 2).join('\n'))
} finally {
  if (kbId) cleanupKnowledgeBase(kbId)
}
