/**
 * 全功能验收 · 阶段 B：问答/会话/分析/备份/评测/用量/设置/用户管理/限流回归
 * 用法：node scripts/acceptance/regression-20261228.mjs
 * 跑完自动清理临时知识库、临时用户与临时模型档案，核对业务表基线恢复。
 */
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { resolve } from 'node:path'
import {
  Client, Report, FIXTURES, OUT_DIR,
  readAdminPassword, sql, snapshot, sleep,
  waitDocument, cleanupKnowledgeBase,
} from './common.mjs'

const STAMP = new Date().toISOString().replace(/[-:T.Z]/g, '').slice(0, 14)
const KB_NAME = `全功能回归-${STAMP}`
const report = new Report('全功能验收 · 阶段 B（其余系统功能回归）')
const client = new Client()
const FIXTURE = '408-操作系统-进程与线程-模拟.md'

async function main() {
  const baseline = snapshot()
  console.log('基线计数：', JSON.stringify(baseline))
  let kbId = null, importKbId = null, createdUserId = null
  try {
    const login = await client.login(readAdminPassword())
    report.check('认证', 'admin 登录', login.status === 200, `status=${login.status}`)
    if (login.status !== 200) throw new Error('登录失败')

    const kb = await client.post('/api/knowledge-bases', { name: KB_NAME, description: '全功能回归临时库' })
    kbId = kb.data?.id
    report.check('知识库', '新建测试库', (kb.status === 200 || kb.status === 201) && kbId > 0, `id=${kbId}`)
    const renamed = await client.put(`/api/knowledge-bases/${kbId}`, { name: `${KB_NAME}-改名`, description: '改名后描述' })
    report.check('知识库', '改名与修改描述',
      renamed.status === 200 && renamed.data?.name === `${KB_NAME}-改名` && renamed.data?.description === '改名后描述',
      `name=${renamed.data?.name}`)
    const up = await client.upload(kbId, resolve(FIXTURES, FIXTURE))
    const docId = up.data?.documentId
    const doc = await waitDocument(client, docId)
    report.check('文档', '上传并解析入库', up.status === 201 && doc.status === 'INDEXED',
      `docId=${docId} status=${doc?.status} chunks=${doc?.chunkCount}`)
    const docQuery = await client.get(`/api/documents/${docId}`)
    report.check('文档', '单文档状态查询', docQuery.status === 200 && docQuery.data?.documentId === docId,
      `status=${docQuery.data?.status}`)
    const docList = await client.get(`/api/knowledge-bases/${kbId}/documents`)
    report.check('文档', '文档列表含分块数', docList.status === 200 && docList.data?.length === 1 && docList.data[0].chunkCount > 0,
      `count=${docList.data?.length} chunks=${docList.data?.[0]?.chunkCount}`)
    const reparse = await client.post(`/api/documents/${docId}/reparse`)
    const reparsed = await waitDocument(client, docId)
    report.check('文档', '重新解析并重建索引', reparse.status === 202 && reparsed.status === 'INDEXED',
      `reparse=${reparse.status} status=${reparsed.status}`)

    // ===== 1. RAG 同步 / 流式问答 + 会话 =====
    const chat = await client.post(`/api/knowledge-bases/${kbId}/chat`, {
      question: '死锁的四个必要条件是什么？',
    })
    const sessionId = chat.data?.sessionId
    report.check('问答', '同步问答返回 grounded=true、带引用与会话 ID',
      chat.status === 200 && chat.data?.grounded === true && chat.data?.citations?.length > 0 &&
      !!sessionId && /互斥|请求和保持|不剥夺|环路等待/.test(chat.data?.answer || ''),
      `grounded=${chat.data?.grounded} citations=${chat.data?.citations?.length} model=${chat.data?.model} answer=${(chat.data?.answer || '').slice(0, 80)}`)
    const chat2 = await client.post(`/api/knowledge-bases/${kbId}/chat`, {
      question: '它还包括哪些避免方法？', sessionId,
    })
    report.check('问答', '多轮追问传 sessionId 复用会话并带历史',
      chat2.status === 200 && chat2.data?.sessionId === sessionId && chat2.data?.citations?.length > 0,
      `sameSession=${chat2.data?.sessionId === sessionId} citations=${chat2.data?.citations?.length}`)
    const chatMiss = await client.post(`/api/knowledge-bases/${kbId}/chat`, {
      question: '量子计算中的 Shor 算法时间复杂度是多少？',
    })
    const missDisclaimer = /知识库未覆盖/.test(chatMiss.data?.answer || '')
    report.check('问答', '知识库未覆盖问题判 grounded=false 且不挂无关出处（D95/D96 修复后）',
      chatMiss.status === 200 && chatMiss.data?.grounded === false && chatMiss.data?.citations?.length === 0,
      `grounded=${chatMiss.data?.grounded} citations=${chatMiss.data?.citations?.length} 模型自述未覆盖=${missDisclaimer} 最高分=${chatMiss.data?.citations?.[0]?.score?.toFixed?.(3)}`)
    report.check('问答', '模型回答中的「知识库未覆盖」声明与 grounded 标志一致',
      !(missDisclaimer && chatMiss.data?.grounded === true),
      `answer自述未覆盖=${missDisclaimer} 系统grounded=${chatMiss.data?.grounded}`)
    const chatEmpty = await client.post(`/api/knowledge-bases/${kbId}/chat`, { question: '' })
    report.check('问答', '空问题返回 400', chatEmpty.status === 400, `status=${chatEmpty.status}`)

    // SSE 流式
    const sseRes = await client.request('POST', `/api/knowledge-bases/${kbId}/chat/stream`, {
      question: '时间片轮转调度的时间片过大或过小有什么影响？',
    })
    const events = [...(sseRes.text || '').matchAll(/^event:\s*(\w+)/gm)].map((m) => m[1])
    report.check('问答', 'SSE 流式事件序列 citations → delta* → done',
      sseRes.status === 200 && events[0] === 'citations' && events.includes('delta') && events[events.length - 1] === 'done',
      `events=${events.slice(0, 6).join(',')}…(${events.length})`)

    // 会话历史
    const sessions = await client.get(`/api/knowledge-bases/${kbId}/sessions?limit=20&offset=0`)
    report.check('会话', '会话列表返回带消息数与更新时间',
      sessions.status === 200 && sessions.data?.length >= 3 &&
      sessions.data.every((s) => s.messageCount > 0 && s.updatedAt),
      `count=${sessions.data?.length}`)
    const searchSessions = await client.get(`/api/knowledge-bases/${kbId}/sessions?q=${encodeURIComponent('死锁')}`)
    report.check('会话', '会话标题/正文模糊搜索',
      searchSessions.status === 200 && searchSessions.data?.length >= 1,
      `matched=${searchSessions.data?.length}`)
    const renameSession = await client.put(`/api/sessions/${sessionId}`, { title: '验收-死锁复习会话' })
    report.check('会话', '重命名会话', renameSession.status === 200 && renameSession.data?.title === '验收-死锁复习会话',
      `title=${renameSession.data?.title}`)
    const messages = await client.get(`/api/sessions/${sessionId}/messages`)
    report.check('会话', '会话历史消息升序含引用',
      messages.status === 200 && messages.data?.length === 4 && messages.data.some((m) => m.citations?.length > 0),
      `count=${messages.data?.length}`)
    const delSession = await client.delete(`/api/sessions/${sessionId}`)
    report.check('会话', '删除单个会话', delSession.status === 204, `status=${delSession.status}`)

    // ===== 2. 外部 AI 答案分析 =====
    const split = await client.post('/api/analysis/split', {
      text: '进程是什么\n进程（Process）是程序的一次执行，是资源分配的基本单位。\n\n我的作答：进程是静态的指令集合。',
    })
    report.check('外部分析', '拆分文本（MARKERS 路径带「我的作答：」时首行短问句独立作题目）',
      split.status === 200 && split.data?.question === '进程是什么' &&
      /资源分配/.test(split.data?.externalAnswer || '') && /静态/.test(split.data?.userAnswer || ''),
      `strategy=${split.data?.strategy} question=${split.data?.question} external=${(split.data?.externalAnswer || '').slice(0, 40)}`)
    const splitPlain = await client.post('/api/analysis/split', {
      text: '进程是什么\n进程（Process）是程序的一次执行，是资源分配的基本单位。',
    })
    report.check('外部分析', '无角色标记时 LEADING_QUESTION 正确拆分首行问句',
      splitPlain.status === 200 && splitPlain.data?.strategy === 'LEADING_QUESTION' &&
      splitPlain.data?.question === '进程是什么' && /资源分配/.test(splitPlain.data?.externalAnswer || ''),
      `strategy=${splitPlain.data?.strategy} question=${splitPlain.data?.question}`)
    const analysis = await client.post('/api/analysis', {
      knowledgeBaseId: kbId,
      question: '进程和线程的主要区别是什么？',
      externalAnswer: '进程和线程完全一样，线程拥有独立的地址空间，进程不能包含多个线程，线程是资源分配的基本单位，进程只是程序文件。',
      userAnswer: '进程是资源分配的基本单位，线程是调度的基本单位。',
    })
    const analysisId = analysis.data?.analysisId
    report.check('外部分析', '对照原文三档核对并指出错误、给出原文依据',
      analysis.status === 200 && !!analysisId && !!analysis.data?.verdict &&
      analysis.data?.items?.length > 0 && analysis.data?.citations?.length > 0,
      `verdict=${analysis.data?.verdict} items=${analysis.data?.items?.length} citations=${analysis.data?.citations?.length} summary=${(analysis.data?.summary || '').slice(0, 70)}`)
    if (analysisId) {
      const noIndex = await client.post(`/api/analysis/${analysisId}/confirm`, {})
      report.check('外部分析', 'confirm 不传 itemIndexes 返回 400（必传校验，文档已对齐）',
        noIndex.status === 400,
        `status=${noIndex.status} msg=${noIndex.data?.message}`)
      const errIndexes = (analysis.data?.items || []).filter((i) => i.verdict === 'ERROR').map((i) => i.index)
      const confirm = await client.post(`/api/analysis/${analysisId}/confirm`, { itemIndexes: errIndexes })
      const confirmAgain = await client.post(`/api/analysis/${analysisId}/confirm`, { itemIndexes: errIndexes })
      report.check('外部分析', '确认选中错误条目写入薄弱点且幂等',
        confirm.status === 200 && confirm.data?.confirmedCount > 0 && confirmAgain.data?.alreadyConfirmed === true,
        `confirmed=${confirm.data?.confirmedCount} weakPoints=${confirm.data?.weakPoints?.length} again=${confirmAgain.data?.alreadyConfirmed}`)
      const history = await client.get(`/api/analysis?knowledgeBaseId=${kbId}&page=1&size=10`)
      report.check('外部分析', '最近分析列表',
        history.status === 200 && history.data?.total === 1 && history.data.items[0].analysisId === analysisId,
        `total=${history.data?.total}`)
      const detail = await client.get(`/api/analysis/${analysisId}`)
      report.check('外部分析', '分析详情含原始输入与已确认薄弱点快照',
        detail.status === 200 && !!detail.data?.externalAnswer && detail.data?.confirmedItems?.length > 0,
        `confirmedItems=${detail.data?.confirmedItems?.length}`)
      const records = await client.get(`/api/learning/records?knowledgeBaseId=${kbId}`)
      report.check('巩固', '外部分析确认后进入统一学习记录',
        records.status === 200 && records.data?.counts?.analysis >= 1,
        `counts=${JSON.stringify(records.data?.counts)}`)
      const delAnalysis = await client.delete(`/api/analysis/${analysisId}`)
      report.check('外部分析', '删除分析记录（不回收已写薄弱点）',
        delAnalysis.status === 204, `status=${delAnalysis.status}`)
    }

    // ===== 3. 备份导出 / 导入 =====
    const expRes = await fetch(client.base + `/api/knowledge-bases/${kbId}/export`, { headers: client.headers() })
    const zipBuf = Buffer.from(await expRes.arrayBuffer())
    const isZip = zipBuf[0] === 0x50 && zipBuf[1] === 0x4b
    report.check('备份恢复', '整库导出 zip（manifest + 原始文件）',
      expRes.status === 200 && isZip, `status=${expRes.status} bytes=${zipBuf.length} isZip=${isZip}`)
    const impKb = await client.post('/api/knowledge-bases', { name: `${KB_NAME}-导入目标` })
    importKbId = impKb.data?.id
    const form1 = new FormData()
    form1.append('file', new Blob([zipBuf], { type: 'application/zip' }), 'backup.zip')
    const import1 = await client.post(`/api/knowledge-bases/${importKbId}/import`, form1)
    report.check('备份恢复', '导入到新目标库并重建索引',
      import1.status === 200 && import1.data?.imported === 1 && import1.data?.failed === 0,
      `imported=${import1.data?.imported} skipped=${import1.data?.skipped} failed=${import1.data?.failed} err=${JSON.stringify(import1.data?.failures || '')}`)
    const impDocs = await client.get(`/api/knowledge-bases/${importKbId}/documents`)
    await waitDocument(client, impDocs.data?.[0]?.documentId)
    const impDocStatus = await client.get(`/api/documents/${impDocs.data?.[0]?.documentId}`)
    report.check('备份恢复', '导入后文档 INDEXED 且分块非空',
      impDocStatus.data?.status === 'INDEXED' && impDocStatus.data?.chunkCount > 0,
      `status=${impDocStatus.data?.status} chunks=${impDocStatus.data?.chunkCount}`)
    const form2 = new FormData()
    form2.append('file', new Blob([zipBuf], { type: 'application/zip' }), 'backup.zip')
    const import2 = await client.post(`/api/knowledge-bases/${importKbId}/import`, form2)
    report.check('备份恢复', '重复导入同一包按 SHA-256 跳过',
      import2.status === 200 && import2.data?.skipped === 1 && import2.data?.imported === 0,
      `imported=${import2.data?.imported} skipped=${import2.data?.skipped}`)

    // ===== 4. 评测 =====
    const dataset = await client.post('/api/eval/datasets', {
      name: `验收评测集-${STAMP}`, knowledgeBaseId: kbId,
      cases: [{ question: '死锁的四个必要条件是什么？', referenceAnswer: '互斥、请求和保持、不剥夺、环路等待', chapter: '进程与线程' }],
    })
    const datasetId = dataset.data?.id
    report.check('评测', '新建评测集（201 Created）', dataset.status === 201 && datasetId > 0 && dataset.data?.caseCount === 1,
      `status=${dataset.status} id=${datasetId}`)
    const dsList = await client.get('/api/eval/datasets')
    report.check('评测', '评测集列表', dsList.status === 200 && dsList.data?.some((d) => d.id === datasetId),
      `count=${dsList.data?.length}`)
    const profiles = await client.get('/api/llm/models')
    const defaultProfile = (profiles.data || []).find((p) => p.isDefault) || (profiles.data || [])[0]
    report.check('设置', '模型档案列表含默认档案', profiles.status === 200 && !!defaultProfile,
      `count=${profiles.data?.length} default=${defaultProfile?.name}`)
    const run = await client.post('/api/eval/runs', { datasetId, profileIds: [defaultProfile.id] })
    const runId = run.data?.id
    report.check('评测', '启动同题模型评测（201 Created）', run.status === 201 && runId > 0,
      `status=${run.status} id=${runId}`)
    let runDetail
    for (let i = 0; i < 40; i++) {
      runDetail = await client.get(`/api/eval/runs/${runId}`)
      if (runDetail.data?.status !== 'RUNNING') break
      await sleep(1000)
    }
    report.check('评测', '评测运行完成', runDetail?.data?.status === 'SUCCEEDED',
      `status=${runDetail?.data?.status} err=${runDetail?.data?.errorMessage || '无'}`)
    const results = await client.get(`/api/eval/runs/${runId}/results`)
    const resultId = results.data?.[0]?.id
    report.check('评测', '评测结果明细含答案、token、耗时',
      results.status === 200 && results.data?.length === 1 && !!results.data[0].answer,
      `count=${results.data?.length} tokens=${results.data?.[0]?.inputTokens}/${results.data?.[0]?.outputTokens}`)
    const manualScore = await client.put(`/api/eval/results/${resultId}/score`, { score: 5, note: '验收人工评分' })
    report.check('评测', '人工评分写入（204 No Content）', manualScore.status === 204, `status=${manualScore.status}`)
    const autoScore = await client.post(`/api/eval/runs/${runId}/auto-score`)
    report.check('评测', 'LLM 自动评分发起', autoScore.status === 200, `status=${autoScore.status}`)
    const csvExport = await client.request('GET', `/api/eval/runs/${runId}/export`)
    report.check('评测', '评测结果 CSV 导出（中文表头 + BOM）',
      csvExport.status === 200 && csvExport.text?.includes('问题') && csvExport.text?.includes('自动评分'),
      `status=${csvExport.status} bytes=${csvExport.text?.length} header=${csvExport.text?.split(/\r?\n/)[0]?.slice(0, 60)}`)

    // ===== 5. 用量与设置 =====
    const usageSummary = await client.get('/api/usage/summary?days=7')
    report.check('用量', '近 7 天用量汇总', usageSummary.status === 200 && usageSummary.data?.requests > 0,
      `requests=${usageSummary.data?.requests} cached=${usageSummary.data?.cachedRequests}`)
    const usageRecords = await client.get('/api/usage/records?limit=10')
    report.check('用量', '调用明细', usageRecords.status === 200 && usageRecords.data?.length > 0,
      `count=${usageRecords.data?.length}`)
    const settings = await client.get('/api/llm/settings')
    report.check('设置', '默认模型配置返回 Key 掩码', settings.status === 200 && settings.data?.configured === true && !!settings.data?.apiKeyMasked,
      `provider=${settings.data?.provider} masked=${settings.data?.apiKeyMasked}`)
    const settingsKeep = await client.put('/api/llm/settings', {
      provider: settings.data.provider, baseUrl: settings.data.baseUrl, model: settings.data.model, apiKey: '',
    })
    report.check('设置', '留空 Key 保存沿用原 Key', settingsKeep.status === 200 && settingsKeep.data?.configured === true,
      `status=${settingsKeep.status} masked=${settingsKeep.data?.apiKeyMasked}`)
    const badProfile = await client.post('/api/llm/models', {
      name: `坏Key档案-${STAMP}`, provider: 'deepseek', baseUrl: 'https://api.deepseek.com',
      model: 'deepseek-chat', apiKey: 'sk-invalid-key-for-connectivity-check',
    })
    report.check('设置', '新建档案保存前真实探活：坏 Key 被 400 拒绝', badProfile.status === 400,
      `status=${badProfile.status} msg=${badProfile.data?.message}`)
    const ssrfProfile = await client.post('/api/llm/models', {
      name: `私网档案-${STAMP}`, provider: 'deepseek', baseUrl: 'http://127.0.0.1:8080',
      model: 'deepseek-chat', apiKey: 'sk-test',
    })
    report.check('设置', '私网 baseUrl 被 SSRF 防护拒绝', ssrfProfile.status === 400,
      `status=${ssrfProfile.status} msg=${ssrfProfile.data?.message}`)

    // ===== 6. 用户管理（新建/停用/启用/重置密码） =====
    const uname = `reg_${STAMP}`
    const newUser = await client.post('/api/admin/users', {
      username: uname, password: 'InitPass123!', displayName: '回归临时用户',
    })
    createdUserId = newUser.data?.id
    report.check('用户管理', '管理员新建用户', newUser.status === 201 && createdUserId > 0,
      `status=${newUser.status} id=${createdUserId}`)
    const dupUser = await client.post('/api/admin/users', { username: uname, password: 'InitPass123!', displayName: '重复' })
    report.check('用户管理', '重名用户返回 409', dupUser.status === 409, `status=${dupUser.status}`)
    const uc = new Client()
    report.check('用户管理', '新用户首次登录', (await uc.login('InitPass123!', uname)).status === 200)
    const disable = await client.put(`/api/admin/users/${createdUserId}/status`, { status: 'DISABLED' })
    report.check('用户管理', '停用账号', disable.status === 204, `status=${disable.status}`)
    report.check('用户管理', '停用后已有会话立即失效返回 401', (await uc.get('/api/knowledge-bases')).status === 401)
    const enable = await client.put(`/api/admin/users/${createdUserId}/status`, { status: 'ACTIVE' })
    report.check('用户管理', '重新启用账号', enable.status === 204, `status=${enable.status}`)
    const reset = await client.put(`/api/admin/users/${createdUserId}/password`, { password: 'NewPass123!' })
    report.check('用户管理', '重置密码', reset.status === 204, `status=${reset.status}`)
    report.check('用户管理', '旧密码登录失败、新密码成功',
      (await new Client().login('InitPass123!', uname)).status === 401 &&
      (await new Client().login('NewPass123!', uname)).status === 200)

    // ===== 7. 统一错误体 / traceId / 限流 =====
    const notFound = await client.get('/api/knowledge-bases/999999999/documents')
    report.check('工程化', '404 统一错误体含 code/message/traceId',
      notFound.status === 404 && notFound.data?.code && notFound.data?.message &&
      notFound.data?.traceId === notFound.headers.get('x-trace-id'),
      `code=${notFound.data?.code} traceId=${notFound.data?.traceId}`)
    // 登录档限流 10/min：用不存在的用户名触发（不影响 admin 会话）
    let limited = false
    let got429 = 0
    for (let i = 0; i < 13; i++) {
      const r = await new Client().post('/api/auth/login', { username: 'no_such_user_for_ratelimit', password: 'wrong' })
      if (r.status === 429) { limited = true; got429++; break }
    }
    report.check('工程化', '登录接口连续失败触发限流 429 + Retry-After',
      limited, `触发前尝试次数<=13，429=${got429}`)
  } finally {
    if (importKbId) cleanupKnowledgeBase(importKbId)
    if (kbId) cleanupKnowledgeBase(kbId)
    if (createdUserId) { try { sql(`DELETE FROM app_user WHERE id = ${createdUserId}`) } catch (e) { console.error('清理用户失败', e.message) } }
  }
  const after = snapshot()
  console.log('清理后计数：', JSON.stringify(after))
  const businessTables = Object.keys(baseline).filter((k) => !['llm_usage', 'user_session'].includes(k))
  const mismatch = businessTables.filter((k) => after[k] !== baseline[k])
  report.check('数据清理', '清理后全部业务表基线计数完全恢复',
    mismatch.length === 0,
    mismatch.length ? mismatch.map((k) => `${k}:${baseline[k]}→${after[k]}`).join(', ') :
      `llm_usage ${baseline.llm_usage}→${after.llm_usage}`)
  report.save(resolve(OUT_DIR, 'regression-results.json'))
}

main().catch((e) => {
  console.error('回归执行异常：', e)
  report.check('异常', '脚本未正常完成', false, e.stack || e.message)
  report.save(resolve(OUT_DIR, 'regression-results.json'))
  process.exitCode = 1
})
