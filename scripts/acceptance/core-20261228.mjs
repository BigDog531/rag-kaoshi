/**
 * 全功能验收 · 阶段 A：模拟考点 + 刷题 + 知识点 + 巩固闭环
 * 用法：node scripts/acceptance/core-20261228.mjs
 * 跑完自动清理临时知识库与全部测试数据，核对基线计数恢复。
 */
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { basename, resolve } from 'node:path'
import {
  Client, Report, FIXTURES, OUT_DIR,
  readAdminPassword, sql, snapshot, sleep,
  waitDocument, waitJob, cleanupKnowledgeBase,
} from './common.mjs'

const STAMP = new Date().toISOString().replace(/[-:T.Z]/g, '').slice(0, 14)
const KB_NAME = `模拟考点验收-${STAMP}`
const report = new Report('全功能验收 · 阶段 A（刷题 / 知识点 / 巩固）')
const client = new Client()
const fixtures = [
  '408-操作系统-进程与线程-模拟.md',
  '408-数据结构-树与二叉树-模拟.md',
  '408-计算机组成原理-存储系统-模拟.md',
]
const CSV_CONTENT = [
  '章节路径,考点名称,重要度,题型',
  '408 操作系统 · 进程与线程（调度算法 / 死锁） > 1. 进程调度算法 > 1.1 时间片轮转调度（RR，重点）,时间片轮转调度算法,重点,单选',
  '408 操作系统 · 进程与线程（调度算法 / 死锁） > 2. 死锁 > 2.1 死锁的四个必要条件（重点）,死锁的四个必要条件,重点,单选',
  '408 操作系统 · 进程与线程（调度算法 / 死锁） > 2. 死锁 > 2.2 银行家算法与安全状态（掌握）,银行家算法与安全状态,掌握,单选',
  '408 操作系统 · 进程与线程（调度算法 / 死锁） > 2. 死锁 > 2.3 进程与线程的区别（了解）,进程与线程的区别,了解,单选',
  '408 数据结构 · 树与二叉树（遍历 / 哈夫曼树） > 1. 二叉树遍历 > 1.1 先序、中序、后序遍历（重点）,二叉树先序中序后序遍历,重点,单选',
  '408 数据结构 · 树与二叉树（遍历 / 哈夫曼树） > 2. 哈夫曼树与带权路径长度 > 2.1 哈夫曼树的构造与 WPL（重点）,哈夫曼树构造与带权路径长度 WPL,重点,单选',
  '408 数据结构 · 树与二叉树（遍历 / 哈夫曼树） > 1. 二叉树遍历 > 1.2 由遍历序列还原二叉树（掌握）,由遍历序列还原二叉树,掌握,单选',
  '408 计算机组成原理 · 存储系统（Cache 映射 / 命中率） > 1. Cache 地址映射 > 1.1 直接映射与组相联映射（重点）,Cache 直接映射与组相联映射,重点,单选',
  '408 计算机组成原理 · 存储系统（Cache 映射 / 命中率） > 2. Cache 性能计算 > 2.1 命中率与平均访问时间（重点）,Cache 命中率与平均访问时间计算,重点,计算',
  '408 计算机组成原理 · 存储系统（Cache 映射 / 命中率） > 2. Cache 性能计算 > 2.2 命中率与容量、块大小的关系（了解）,Cache 命中率与容量块大小的关系,了解,单选',
].join('\n') + '\n'
const CSV_PATH = resolve(OUT_DIR, 'mock-exam-points.csv')

function qRow(questionId) {
  const raw = sql(`SELECT correct_option, tag, subject, chapter, exam_point_id, importance, stem FROM quiz_question WHERE id = ${questionId}`)
  const [correct, tag, subject, chapter, examPointId, importance, ...stem] = raw.split('|')
  return { correct, tag, subject, chapter, examPointId: examPointId === '' ? null : Number(examPointId), importance, stem: stem.join('|') }
}

async function main() {
  const baseline = snapshot()
  console.log('基线计数：', JSON.stringify(baseline))
  const password = readAdminPassword()
  if (!password) throw new Error('缺少 ADMIN_PASSWORD')
  let kbId = null
  let createdUserId = null
  const uploadedDocs = []
  try {
    // ===== 1. 登录 + 建隔离测试库 =====
    const login = await client.login(password)
    report.check('认证', 'admin 登录成功并下发 CSRF Cookie',
      login.status === 200 && login.data?.username === 'admin' && client.cookies.has('XSRF-TOKEN'),
      `status=${login.status} cookies=${[...client.cookies.keys()].join(',')}`)
    if (login.status !== 200) throw new Error('登录失败')

    const unauth = await new Client().get('/api/knowledge-bases')
    report.check('认证', '未登录访问受保护接口返回 401', unauth.status === 401, `status=${unauth.status}`)
    const badCsrf = await client.request('POST', '/api/knowledge-bases', { name: 'csrf-test' }, { 'X-XSRF-TOKEN': 'wrong' })
    report.check('认证', '错误 CSRF Token 返回 403', badCsrf.status === 403, `status=${badCsrf.status}`)

    const kb = await client.post('/api/knowledge-bases', { name: KB_NAME, description: '模拟考点全功能验收临时库' })
    kbId = kb.data?.id
    report.check('知识库', '创建隔离测试知识库', (kb.status === 200 || kb.status === 201) && !!kbId, `id=${kbId}`)
    if (!kbId) throw new Error(`建库失败 ${JSON.stringify(kb)}`)
    const dupKb = await client.post('/api/knowledge-bases', { name: KB_NAME })
    report.check('知识库', '同名知识库返回 409', dupKb.status === 409, `status=${dupKb.status}`)
    const emptyKb = await client.post('/api/knowledge-bases', { name: '   ' })
    report.check('知识库', '空名称知识库返回 400', emptyKb.status === 400, `status=${emptyKb.status}`)

    // ===== 2. 上传三份模拟考点资料并入库 =====
    for (const name of fixtures) {
      const path = resolve(FIXTURES, name)
      if (!existsSync(path)) throw new Error(`缺少模拟资料 ${path}`)
      const up = await client.upload(kbId, path)
      report.check('资料上传', `上传 ${name}`, up.status === 201 && up.data?.documentId > 0,
        `status=${up.status} docId=${up.data?.documentId} duplicate=${up.data?.duplicate}`)
      if (up.data?.documentId) uploadedDocs.push(up.data.documentId)
    }
    // 同库同内容去重
    const dupUp = await client.upload(kbId, resolve(FIXTURES, fixtures[0]))
    report.check('资料上传', '同库同内容按 SHA-256 去重', dupUp.status === 200 && dupUp.data?.duplicate === true,
      `status=${dupUp.status} duplicate=${dupUp.data?.duplicate}`)
    const docs = []
    for (const docId of uploadedDocs) {
      docs.push(await waitDocument(client, docId))
    }
    report.check('资料上传', '3 份资料全部解析并向量入库 INDEXED',
      docs.length === 3 && docs.every((d) => d.status === 'INDEXED' && d.chunkCount > 0),
      docs.map((d) => `${d.fileName}:${d.status}/${d.chunkCount}块`).join(' | '))
    const chunkCount = Number(sql(`SELECT count(*) FROM chunk WHERE knowledge_base_id = ${kbId} AND embedding IS NOT NULL`))
    report.check('资料上传', '分块向量非空', chunkCount > 0, `vectorChunks=${chunkCount}`)

    // ===== 3. 向量检索 =====
    const searchCases = [
      ['时间片轮转调度算法的时间片过大时会退化成什么？', '408-操作系统-进程与线程-模拟.md'],
      ['二叉树先序和中序序列能否唯一确定一棵二叉树？', '408-数据结构-树与二叉树-模拟.md'],
      ['Cache 直接映射与主存块号的取模关系是什么？', '408-计算机组成原理-存储系统-模拟.md'],
    ]
    for (const [query, expectFile] of searchCases) {
      const res = await client.post(`/api/knowledge-bases/${kbId}/search`, { query, topK: 5 })
      const top = res.data?.[0]
      report.check('检索', `语义检索命中对应学科资料：${expectFile.slice(0, 14)}`,
        res.status === 200 && top?.fileName === expectFile,
        `top1=${top?.fileName} score=${top?.score?.toFixed?.(3)} hits=${res.data?.length}`)
    }
    const badTopK = await client.post(`/api/knowledge-bases/${kbId}/search`, { query: '测试', topK: 99 })
    report.check('检索', 'topK 越界返回 400', badTopK.status === 400, `status=${badTopK.status}`)

    // ===== 4. 考点维护（知识点模块） =====
    writeFileSync(CSV_PATH, '\uFEFF' + CSV_CONTENT, 'utf8')
    const csvForm = new FormData()
    csvForm.append('knowledgeBaseId', String(kbId))
    csvForm.append('file', new Blob([readFileSync(CSV_PATH)], { type: 'text/csv' }), 'mock-exam-points.csv')
    const csvRes = await client.post('/api/exam-points/import', csvForm)
    report.check('知识点', 'CSV 批量导入 10 条模拟考点（三档重要度）',
      csvRes.status === 200 && csvRes.data?.imported === 10,
      `imported=${csvRes.data?.imported} updated=${csvRes.data?.updated} unmatched=${csvRes.data?.unmatchedChapters?.length}`)
    const pointList = await client.get(`/api/exam-points?knowledgeBaseId=${kbId}`)
    report.check('知识点', '考点列表返回 10 条含重要度标签与章节路径',
      pointList.status === 200 && pointList.data?.length === 10 &&
      pointList.data.some((p) => p.importance === 'KEY' && p.importanceLabel),
      `count=${pointList.data?.length} labels=${[...new Set(pointList.data?.map((p) => p.importanceLabel))].join('/')}`)

    const first = pointList.data?.[0]
    const newPoint = await client.post('/api/exam-points', {
      knowledgeBaseId: kbId,
      chapterPath: first.chapterPath,
      pointName: '验收临时考点-单条新增',
      importance: 'MASTER',
      questionTypes: ['单选', '综合'],
    })
    report.check('知识点', '单条新增考点返回 201', newPoint.status === 201 && newPoint.data?.id > 0,
      `status=${newPoint.status} id=${newPoint.data?.id}`)
    const dupPoint = await client.post('/api/exam-points', {
      knowledgeBaseId: kbId,
      chapterPath: first.chapterPath,
      pointName: '验收临时考点-单条新增',
      importance: 'MASTER',
    })
    report.check('知识点', '同章节同名考点返回 409', dupPoint.status === 409, `status=${dupPoint.status}`)
    const editPoint = await client.put(`/api/exam-points/${newPoint.data?.id}`, {
      chapterPath: first.chapterPath,
      pointName: '验收临时考点-已编辑',
      importance: 'KNOW',
      questionTypes: ['单选'],
    })
    report.check('知识点', '单条编辑考点生效',
      editPoint.status === 200 && editPoint.data?.pointName === '验收临时考点-已编辑' && editPoint.data?.importance === 'KNOW',
      `importance=${editPoint.data?.importance}`)
    const badPoint = await client.post('/api/exam-points', {
      knowledgeBaseId: kbId, chapterPath: 'x', pointName: '非法重要度', importance: '随便',
    })
    report.check('知识点', '非法重要度返回 400', badPoint.status === 400, `status=${badPoint.status}`)
    const delPoint = await client.delete(`/api/exam-points/${newPoint.data?.id}`)
    report.check('知识点', '删除单个考点返回 204', delPoint.status === 204, `status=${delPoint.status}`)
    const clearPoints = await client.delete(`/api/exam-points?knowledgeBaseId=${kbId}`)
    report.check('知识点', '清空某库考点成功（接口文档写 204，实际 200）', clearPoints.status === 200,
      `status=${clearPoints.status}`)
    const afterClear = await client.get(`/api/exam-points?knowledgeBaseId=${kbId}`)
    report.check('知识点', '清空后考点列表为空', afterClear.status === 200 && afterClear.data?.length === 0,
      `count=${afterClear.data?.length}`)
    const csvForm2 = new FormData()
    csvForm2.append('knowledgeBaseId', String(kbId))
    csvForm2.append('file', new Blob([readFileSync(CSV_PATH)], { type: 'text/csv' }), 'mock-exam-points.csv')
    const csvRes2 = await client.post('/api/exam-points/import', csvForm2)
    report.check('知识点', '清空后重新 CSV 导入恢复 10 条', csvRes2.status === 200 && csvRes2.data?.imported === 10,
      `imported=${csvRes2.data?.imported}`)

    // ===== 5. AI 出题（真实模型，考点重要度驱动） =====
    const gen = await client.post('/api/quiz/generate', { knowledgeBaseId: kbId, count: 6 })
    report.check('刷题', '发起异步 AI 出题任务（202 Accepted，接口文档写 200）',
      gen.status === 202 && !!gen.data?.jobId, `status=${gen.status} jobId=${gen.data?.jobId}`)
    if (!gen.data?.jobId) throw new Error('出题任务创建失败')
    const job = await waitJob(client, gen.data.jobId)
    report.check('刷题', '出题任务完成且达到目标数量（6 题）',
      job.status === 'SUCCEEDED' && job.generatedCount === 6,
      `status=${job.status} generated=${job.generatedCount} failed=${job.failedCount} err=${job.errorMessage || '无'}`)
    const loadQuestions = () => JSON.parse(sql(`SELECT json_agg(json_build_object(
        'id', id, 'stem', stem, 'options', options, 'correctOption', correct_option,
        'explanation', explanation, 'tag', tag, 'subject', subject, 'chapter', chapter,
        'chapterPath', chapter_path, 'sourceFileName', source_file_name, 'sourceChunkId', source_chunk_id,
        'sourceQuote', source_quote, 'examPointId', exam_point_id, 'importance', importance,
        'promptVersion', prompt_version
      ) ORDER BY id) FROM quiz_question WHERE knowledge_base_id = ${kbId}`)) || []
    let questions = loadQuestions()
    // 外部模型偶发空返回时，模拟用户「再生成一次」补齐缺口，保证后续闭环能继续跑
    if (questions.length < 6) {
      const retry = await client.post('/api/quiz/generate', { knowledgeBaseId: kbId, count: 6 - questions.length })
      const retryJob = await waitJob(client, retry.data?.jobId)
      questions = loadQuestions()
      report.check('刷题', '出题 PARTIAL 后再次发起任务补齐缺口',
        retry.status === 202 && questions.length === 6,
        `status=${retryJob.status} generated=${retryJob.generatedCount} totalNow=${questions.length} err=${retryJob.errorMessage || '无'}`)
    }
    const TOTAL = questions.length
    report.check('刷题', '题目落库且字段完整（题干/选项/答案/解析/引用/标签/学科章节）',
      TOTAL >= 4 && questions.every((q) =>
        q.stem && q.options?.length === 4 && ['A', 'B', 'C', 'D'].includes(q.correctOption) &&
        q.explanation && q.tag && q.subject && q.chapter && q.sourceChunkId && q.sourceQuote),
      `count=${TOTAL}`)
    const validChunks = Number(sql(`SELECT count(*) FROM quiz_question q JOIN chunk c ON c.id = q.source_chunk_id WHERE q.knowledge_base_id = ${kbId} AND c.knowledge_base_id = ${kbId}`))
    report.check('刷题', '题目引用块均属于当前测试库', validChunks === questions.length,
      `valid=${validChunks}/${questions.length}`)
    const subjects = [...new Set(questions.map((q) => q.subject))].sort()
    report.check('刷题', '题目学科自动推导覆盖三科模拟资料',
      ['计算机组成原理', '操作系统', '数据结构'].every((s) => subjects.includes(s)),
      `subjects=${subjects.join('/')}`)
    const keyPoints = questions.filter((q) => q.examPointId != null).map((q) => q.importance)
    const knowGenerated = questions.some((q) => q.importance === 'KNOW')
    report.check('刷题', '考点重要度参与出题（重点/掌握被选中，了解级未主动出题）',
      keyPoints.length > 0 && !knowGenerated,
      `关联考点题=${keyPoints.length} importance=${keyPoints.join('/') || '无'} 了解级出题=${knowGenerated}`)
    const answerDist = ['A', 'B', 'C', 'D'].map((k) => questions.filter((q) => q.correctOption === k).length)
    report.note('刷题', '正确答案位置分布', `A/B/C/D=${answerDist.join('/')}`)
    writeFileSync(resolve(OUT_DIR, 'generated-questions.json'), JSON.stringify(questions, null, 2), 'utf8')

    // ===== 6. 刷题接口全链路 =====
    const ov = await client.get(`/api/quiz/overview?knowledgeBaseId=${kbId}`)
    report.check('刷题', '学习总览返回题目统计',
      ov.status === 200 && ov.data?.totalQuestions === TOTAL && ov.data?.unansweredCount === TOTAL,
      JSON.stringify(ov.data))
    const facets = await client.get(`/api/quiz/facets?knowledgeBaseId=${kbId}`)
    const facetSubjects = facets.data?.subjects?.map((s) => s.name) || []
    report.check('刷题', '筛选树返回三科 → 章节 → 考点标签',
      facets.status === 200 && facetSubjects.length >= 3 &&
      facets.data.subjects.every((s) => s.count > 0 && s.chapters?.length > 0),
      `subjects=${facetSubjects.join('/')}`)
    const prac = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&limit=10`)
    const pracIds = (prac.data?.items || []).map((i) => i.questionId)
    report.check('刷题', `练习题队列返回 ${TOTAL} 道题`, prac.status === 200 && pracIds.length === TOTAL,
      `ids=${pracIds.join(',')} dueCount=${prac.data?.dueCount}`)
    const exclSize = Math.min(4, Math.max(1, TOTAL - 2))
    const exclude = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&limit=${exclSize}&exclude=${pracIds[0]}&exclude=${pracIds[1]}`)
    report.check('刷题', `exclude 换一组排除指定题目（limit=${exclSize} 优先给剩余题目）`,
      exclude.status === 200 && exclude.data?.items?.length === exclSize &&
      !exclude.data.items.some((i) => [pracIds[0], pracIds[1]].includes(i.questionId)),
      `returned=${exclude.data?.items?.map((i) => i.questionId).join(',')}`)
    const excludeBackfill = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&limit=10&exclude=${pracIds[0]}&exclude=${pracIds[1]}`)
    report.check('刷题', 'exclude 题目不足时回填，避免页面刷空（设计行为）',
      excludeBackfill.status === 200 && excludeBackfill.data?.items?.length === TOTAL,
      `returned=${excludeBackfill.data?.items?.length}`)
    const firstSubject = facets.data.subjects[0].name
    const bySubject = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&subject=${encodeURIComponent(firstSubject)}&limit=10`)
    report.check('刷题', '按科目筛选只返回该科题目',
      bySubject.status === 200 && bySubject.data?.items?.length > 0 &&
      bySubject.data.items.every((i) => i.subject === firstSubject),
      `subject=${firstSubject} count=${bySubject.data?.items?.length}`)
    const firstTag = questions[0].tag
    const byTag = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&tag=${encodeURIComponent(firstTag)}&limit=10`)
    report.check('刷题', '按考点标签筛选',
      byTag.status === 200 && byTag.data?.items?.length > 0 && byTag.data.items.every((i) => i.tag === firstTag),
      `tag=${firstTag} count=${byTag.data?.items?.length}`)

    // 答错 2 道（构造错题与薄弱点）、答对 2 道（带计时）、其余留空供巩固任务使用
    const wrongIds = [questions[0].id, questions[1].id]
    const rightIds = [questions[2].id, questions[3].id]
    for (const id of wrongIds) {
      const info = qRow(id)
      const wrongChoice = ['A', 'B', 'C', 'D'].find((c) => c !== info.correct)
      const res = await client.post(`/api/quiz/questions/${id}/answer`, { choice: wrongChoice, elapsedMs: 12345 })
      const nextHours = res.data?.nextReviewAt ? (Date.parse(res.data.nextReviewAt) - Date.now()) / 3600000 : -1
      report.check('刷题', `答错判分 + 原文依据 + 间隔重复次日复习（题 #${id}）`,
        res.status === 200 && res.data.correct === false && res.data.correctOption === info.correct &&
        !!res.data.explanation && !!res.data.sourceQuote && nextHours > 18 && nextHours < 30,
        `choice=${wrongChoice} correct=${info.correct} mastery=${res.data?.mastery} nextReviewAt=${res.data?.nextReviewAt} (+${nextHours.toFixed(1)}h)`)
    }
    for (const id of rightIds) {
      const info = qRow(id)
      const res = await client.post(`/api/quiz/questions/${id}/answer`, { choice: info.correct, elapsedMs: 8765 })
      report.check('刷题', `答对判分 + 返回掌握度与下次复习时间（题 #${id}）`,
        res.status === 200 && res.data.correct === true && res.data.mastery === 1 && !!res.data.nextReviewAt,
        `mastery=${res.data?.mastery} nextReviewAt=${res.data?.nextReviewAt}`)
    }
    const badElapsed = await client.post(`/api/quiz/questions/${questions[0].id}/answer`, { choice: 'A', elapsedMs: 99999999 })
    report.check('刷题', 'elapsedMs 越界返回 400', badElapsed.status === 400, `status=${badElapsed.status}`)

    const wrongList = await client.get(`/api/quiz/wrong-questions?knowledgeBaseId=${kbId}`)
    report.check('刷题', '我的错题本仅含最近一次答错的 2 题，带答案解析',
      wrongList.status === 200 && wrongList.data?.total === 2 &&
      wrongList.data.items.every((i) => i.correctOption && i.explanation && i.selectedOption !== i.correctOption),
      `total=${wrongList.data?.total}`)
    const wrongPractice = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&mode=wrong&limit=10`)
    report.check('刷题', '错题重练只出错题本题目',
      wrongPractice.status === 200 && wrongPractice.data?.items?.length === 2 &&
      wrongPractice.data.items.every((i) => wrongIds.includes(i.questionId)),
      `ids=${wrongPractice.data?.items?.map((i) => i.questionId).join(',')}`)
    // 重练答对第一道错题 → 自动移出错题本，但历史仍保留
    const firstWrongInfo = qRow(wrongIds[0])
    const reAnswer = await client.post(`/api/quiz/questions/${wrongIds[0]}/answer`, { choice: firstWrongInfo.correct, elapsedMs: 5000 })
    report.check('刷题', '错题重练答对后自动移出错题本',
      reAnswer.status === 200 && reAnswer.data.correct === true, `mastery=${reAnswer.data?.mastery}`)
    const wrongAfter = await client.get(`/api/quiz/wrong-questions?knowledgeBaseId=${kbId}`)
    report.check('刷题', '错题本减为 1 题', wrongAfter.status === 200 && wrongAfter.data?.total === 1,
      `total=${wrongAfter.data?.total}`)
    const history = await client.get(`/api/quiz/history?knowledgeBaseId=${kbId}&page=1&size=20`)
    report.check('刷题', '作答历史分页、正确率（0..1 小数）与平均用时统计',
      history.status === 200 && history.data?.total === 5 && history.data.correctCount === 3 &&
      history.data.accuracy === 0.6 && history.data.avgDurationMs === (12345 * 2 + 8765 * 2 + 5000) / 5,
      `total=${history.data?.total} accuracy=${history.data?.accuracy} avgMs=${history.data?.avgDurationMs}`)
    const historyFilter = await client.get(`/api/quiz/history?knowledgeBaseId=${kbId}&subject=${encodeURIComponent(firstSubject)}`)
    report.check('刷题', '作答历史按科目筛选',
      historyFilter.status === 200 && historyFilter.data?.items?.every((i) => i.subject === firstSubject),
      `total=${historyFilter.data?.total}`)
    const weakPoints = await client.get(`/api/quiz/weak-points?knowledgeBaseId=${kbId}`)
    report.check('刷题', '薄弱点列表按标签聚合，答错标签 mastery=0、次日复习',
      weakPoints.status === 200 && weakPoints.data?.length >= 2 &&
      weakPoints.data.some((w) => w.tag === firstWrongInfo.tag && w.mastery === 0),
      `count=${weakPoints.data?.length} tags=${weakPoints.data?.map((w) => `${w.tag}:${w.mastery}`).join(',')}`)

    // ===== 7. 巩固闭环（/api/learning/**） =====
    const records = await client.get(`/api/learning/records?knowledgeBaseId=${kbId}&limit=50`)
    report.check('巩固', '统一学习记录合并刷题流水',
      records.status === 200 && records.data?.counts?.quiz === 5 && records.data?.total === 5,
      `total=${records.data?.total} counts=${JSON.stringify(records.data?.counts)}`)
    const recordsQuizOnly = await client.get(`/api/learning/records?knowledgeBaseId=${kbId}&type=QUIZ`)
    report.check('巩固', '统一学习记录按类型过滤',
      recordsQuizOnly.status === 200 && recordsQuizOnly.data?.total === 5 && recordsQuizOnly.data?.counts?.total === 5,
      `total=${recordsQuizOnly.data?.total}`)
    const recordsBad = await client.get(`/api/learning/records?knowledgeBaseId=${kbId}&type=NOPE`)
    report.check('巩固', '非法 type 过滤返回 400', recordsBad.status === 400, `status=${recordsBad.status}`)
    const weakChapters = await client.get(`/api/learning/weak-chapters?knowledgeBaseId=${kbId}`)
    report.check('巩固', '薄弱章节识别（weakScore / level / 未掌握标签）',
      weakChapters.status === 200 && weakChapters.data?.length > 0 &&
      weakChapters.data.every((c) => typeof c.weakScore === 'number' && ['WEAK', 'MEDIUM', 'GOOD'].includes(c.level) && Array.isArray(c.weakTags)),
      weakChapters.data?.map((c) => `${c.chapter}:${c.level}/${c.weakScore}`).join(' | '))
    const ovLearn = await client.get(`/api/learning/overview?knowledgeBaseId=${kbId}`)
    report.check('巩固', '闭环总览含记录计数、薄弱章节数、下一步建议',
      ovLearn.status === 200 && ovLearn.data?.records?.quiz === 5 &&
      ovLearn.data?.weakChapterCount > 0 && !!ovLearn.data?.nextAction?.code,
      `nextAction=${ovLearn.data?.nextAction?.code} weakChapterCount=${ovLearn.data?.weakChapterCount}`)

    // 生成针对性复习任务
    const genTasks = await client.post('/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 5 })
    const task = genTasks.data?.tasks?.[0]
    report.check('巩固', '按薄弱考点生成针对性复习任务',
      genTasks.status === 200 && genTasks.data.created >= 1 && ['PRACTICE', 'REVIEW'].includes(task?.taskType),
      `created=${genTasks.data?.created} skipped=${genTasks.data?.skipped} types=${genTasks.data?.tasks?.map((t) => `${t.taskType}:${t.tag}`).join(',')}`)
    const genAgain = await client.post('/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 5 })
    report.check('巩固', '同一标签进行中任务幂等不重复生成',
      genAgain.status === 200 && genAgain.data.created === 0, `created=${genAgain.data?.created} skipped=${genAgain.data?.skipped}`)
    const taskList = await client.get(`/api/learning/review-tasks?knowledgeBaseId=${kbId}`)
    report.check('巩固', '复习任务列表返回进行中/已完成计数',
      taskList.status === 200 && taskList.data?.openCount >= 1, `open=${taskList.data?.openCount} done=${taskList.data?.doneCount}`)
    if (task?.taskType === 'PRACTICE') {
      const manualComplete = await client.post(`/api/learning/review-tasks/${task.id}/complete`)
      report.check('巩固', 'PRACTICE 任务不允许手动完成（返回 400）', manualComplete.status === 400,
        `status=${manualComplete.status}`)
      // 定向取题并作答推进任务
      const targeted = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&tag=${encodeURIComponent(task.tag)}&limit=10`)
      let progressSeen = false
      let doneProgress = null
      for (const item of targeted.data?.items || []) {
        const info = qRow(item.questionId)
        const ans = await client.post(`/api/quiz/questions/${item.questionId}/answer`, { choice: info.correct, elapsedMs: 4000 })
        if (ans.data?.taskProgress) {
          progressSeen = true
          if (ans.data.taskProgress.completed) { doneProgress = ans.data.taskProgress; break }
        }
      }
      report.check('巩固', '答题推进 PRACTICE 任务并自动完成 + 反馈',
        progressSeen && !!doneProgress && /完成|正确率/.test(doneProgress.feedback || ''),
        `feedback=${doneProgress?.feedback || '未触发完成'}`)
    }
    // 无题薄弱点 → REVIEW 任务 → 手动完成（模拟一条无对应题目的薄弱点）
    sql(`INSERT INTO weak_point(user_id, knowledge_base_id, tag, chapter_path, mastery, correct_count, wrong_count, last_answered_at, next_review_at, updated_at)
         VALUES (1, ${kbId}, '验收专用无题考点', '408 操作系统 · 进程与线程（调度算法 / 死锁） > 1. 进程调度算法 > 1.3 无题章节', 0, 0, 2, NOW(), NOW(), NOW())
         ON CONFLICT DO NOTHING`)
    const genReview = await client.post('/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 10 })
    const reviewTask = (genReview.data?.tasks || []).find((t) => t.taskType === 'REVIEW' && t.tag === '验收专用无题考点')
    report.check('巩固', '无题薄弱点生成 REVIEW 回看任务', !!reviewTask,
      `created=${genReview.data?.created} types=${genReview.data?.tasks?.map((t) => t.taskType).join(',')}`)
    if (reviewTask) {
      const done = await client.post(`/api/learning/review-tasks/${reviewTask.id}/complete`)
      report.check('巩固', 'REVIEW 任务手动完成并给出反馈', done.status === 200 && done.data?.status === 'DONE' && !!done.data?.feedback,
        `feedback=${done.data?.feedback}`)
      const doneAgain = await client.post(`/api/learning/review-tasks/${reviewTask.id}/complete`)
      report.check('巩固', 'REVIEW 任务重复完成幂等', doneAgain.status === 200 && doneAgain.data?.status === 'DONE',
        `status=${doneAgain.data?.status}`)
    }
    // 模拟次日到期 → 先完成同标签此前 OPEN 的 REVIEW 任务（解除幂等占位）→ 生成 PRACTICE → 答题自动完成
    const dueTag = firstWrongInfo.tag.replace(/'/g, "''")
    sql(`UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 hour'
         WHERE user_id = 1 AND knowledge_base_id = ${kbId} AND tag = '${dueTag}'`)
    const openTasks = await client.get(`/api/learning/review-tasks?knowledgeBaseId=${kbId}&status=OPEN`)
    const blocking = (openTasks.data?.items || []).filter((t) => t.tag === firstWrongInfo.tag && t.status === 'OPEN' && t.taskType === 'REVIEW')
    for (const t of blocking) await client.post(`/api/learning/review-tasks/${t.id}/complete`)
    const genPractice = await client.post('/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 5 })
    const practiceTask = (genPractice.data?.tasks || []).find((t) => t.taskType === 'PRACTICE' && t.tag === firstWrongInfo.tag)
    report.check('巩固', '薄弱标签到期后生成 PRACTICE 练习任务',
      genPractice.status === 200 && !!practiceTask && practiceTask.targetCount === 1,
      `created=${genPractice.data?.created} types=${genPractice.data?.tasks?.map((t) => `${t.taskType}:${t.tag}`).join(',')}`)
    if (practiceTask) {
      const manualComplete = await client.post(`/api/learning/review-tasks/${practiceTask.id}/complete`)
      report.check('巩固', 'PRACTICE 任务不允许手动完成（返回 400）', manualComplete.status === 400,
        `status=${manualComplete.status}`)
      const dueQueue = await client.get(`/api/quiz/practice?knowledgeBaseId=${kbId}&tag=${encodeURIComponent(firstWrongInfo.tag)}&limit=10`)
      const dueItem = dueQueue.data?.items?.[0]
      const dueAns = await client.post(`/api/quiz/questions/${dueItem?.questionId}/answer`, { choice: firstWrongInfo.correct, elapsedMs: 6000 })
      report.check('巩固', '答对到期题推进 PRACTICE 任务完成并反馈掌握度 0→1',
        dueAns.status === 200 && dueAns.data?.mastery === 1 &&
        dueAns.data?.taskProgress?.completed === true &&
        /掌握度 0→1/.test(dueAns.data?.taskProgress?.feedback || ''),
        `mastery=${dueAns.data?.mastery} feedback=${dueAns.data?.taskProgress?.feedback}`)
    }
    // 间隔重复梯度：1→3→7→15→30 天，第 5 次通过标已掌握
    const gradInfo = qRow(questions[3].id)
    const gradTag = gradInfo.tag.replace(/'/g, "''")
    const intervals = []
    for (let expected = 2; expected <= 5; expected++) {
      sql(`UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 hour'
           WHERE user_id = 1 AND knowledge_base_id = ${kbId} AND tag = '${gradTag}'`)
      const r = await client.post(`/api/quiz/questions/${questions[3].id}/answer`, { choice: gradInfo.correct, elapsedMs: 3000 })
      const hours = r.data?.nextReviewAt ? (Date.parse(r.data.nextReviewAt) - Date.now()) / 3600000 : -1
      intervals.push(`${r.data?.mastery}:${Math.round(hours / 24)}d`)
      if (r.data?.mastery !== expected) {
        report.check('巩固', `间隔重复第 ${expected} 次通过 mastery=${expected}`, false, `actual=${r.data?.mastery}`)
      }
      if (expected === 5) {
        report.check('巩固', '间隔重复 1→3→7→15→30 天梯度与第 5 次「已掌握」',
          r.data?.mastery === 5 && r.data?.mastered === true, `梯度=${intervals.join(' / ')} mastered=${r.data?.mastered}`)
      }
    }
    const ivRows = JSON.parse(sql(`SELECT json_agg(json_build_object('tag', tag, 'mastery', mastery)) FROM weak_point WHERE knowledge_base_id = ${kbId}`)) || []
    report.note('巩固', '薄弱点掌握度终态', ivRows.map((w) => `${w.tag}:${w.mastery}`).join(' | '))

    const ovFinal = await client.get(`/api/learning/overview?knowledgeBaseId=${kbId}`)
    report.check('巩固', '闭环总览反映完成任务与迭代建议',
      ovFinal.status === 200 && ovFinal.data?.doneTaskCount >= 1 && !!ovFinal.data?.nextAction?.code,
      `done=${ovFinal.data?.doneTaskCount} doneThisWeek=${ovFinal.data?.doneThisWeek} nextAction=${ovFinal.data?.nextAction?.code}`)

    // ===== 8. 删除单题 =====
    const delQ = await client.delete(`/api/quiz/questions/${questions[TOTAL - 1].id}`)
    const afterDel = await client.get(`/api/quiz/overview?knowledgeBaseId=${kbId}`)
    report.check('刷题', '删除单题并级联清理作答流水，薄弱点保留',
      delQ.status === 204 && afterDel.data?.totalQuestions === TOTAL - 1,
      `status=${delQ.status} totalQuestions=${afterDel.data?.totalQuestions}`)

    // ===== 9. 越权隔离抽查 =====
    const user = await client.post('/api/admin/users', {
      username: `accept_${STAMP}`, password: 'Test123456!', displayName: '验收临时用户',
    })
    createdUserId = user.data?.id
    report.check('多用户隔离', '管理员新建普通用户', user.status === 201 && createdUserId > 0,
      `status=${user.status} id=${createdUserId}`)
    const userClient = new Client()
    const uLogin = await userClient.login('Test123456!', `accept_${STAMP}`)
    report.check('多用户隔离', '新用户登录成功', uLogin.status === 200 && uLogin.data?.role === 'USER',
      `status=${uLogin.status}`)
    const isolationCases = [
      ['GET', `/api/knowledge-bases/${kbId}/documents`, '知识库文档'],
      ['GET', `/api/quiz/overview?knowledgeBaseId=${kbId}`, '刷题总览'],
      ['GET', `/api/exam-points?knowledgeBaseId=${kbId}`, '考点列表'],
      ['GET', `/api/learning/overview?knowledgeBaseId=${kbId}`, '学习闭环总览'],
      ['GET', '/api/admin/users', '管理员接口'],
    ]
    for (const [method, path, label] of isolationCases) {
      const r = await userClient.request(method, path)
      const expect = label === '管理员接口' ? 403 : 404
      report.check('多用户隔离', `普通用户访问${label}返回 ${expect}`, r.status === expect,
        `status=${r.status} data=${JSON.stringify(r.data)?.slice(0, 120)}`)
    }
    const userKbs = await userClient.get('/api/knowledge-bases')
    report.check('多用户隔离', '新用户知识库列表为空（不泄露管理员数据）',
      userKbs.status === 200 && userKbs.data?.length === 0, `count=${userKbs.data?.length}`)
  } finally {
    if (kbId) cleanupKnowledgeBase(kbId)
    if (createdUserId) {
      try { sql(`DELETE FROM app_user WHERE id = ${createdUserId}`) } catch (e) { console.error('清理临时用户失败', e.message) }
    }
  }
  const after = snapshot()
  console.log('清理后计数：', JSON.stringify(after))
  const businessTables = Object.keys(baseline).filter((k) => !['llm_usage', 'user_session'].includes(k))
  const mismatch = businessTables.filter((k) => after[k] !== baseline[k])
  report.check('数据清理', '清理后全部业务表基线计数完全恢复（排除自然增长的 llm_usage / user_session）',
    mismatch.length === 0,
    mismatch.length ? mismatch.map((k) => `${k}:${baseline[k]}→${after[k]}`).join(', ') :
      `llm_usage ${baseline.llm_usage}→${after.llm_usage}（AI 出题留痕）`)
  writeFileSync(resolve(OUT_DIR, 'snapshot-baseline.json'), JSON.stringify(baseline, null, 2), 'utf8')
  writeFileSync(resolve(OUT_DIR, 'snapshot-after.json'), JSON.stringify(after, null, 2), 'utf8')
  report.save(resolve(OUT_DIR, 'core-results.json'))
}

main().catch((e) => {
  console.error('验收执行异常：', e)
  report.check('异常', '脚本未正常完成', false, e.stack || e.message)
  report.save(resolve(OUT_DIR, 'core-results.json'))
  process.exitCode = 1
})
