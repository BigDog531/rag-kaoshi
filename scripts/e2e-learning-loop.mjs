/**
 * 学习闭环端到端实跑脚本（本地验收用，跑完自动清理自己产生的测试数据）。
 *
 * 流程：登录 admin → 建临时知识库 + 3 道题 + 1 条资料分析 + 1 条问答记录
 *   → 统一学习记录 → 答错一题 → 薄弱章节识别 → 生成针对性练习任务
 *   → 按考点定向取题 → 答对目标题数 → 任务自动完成 + 掌握度反馈
 *   → 总览下一步提示迭代 → 再生成新一轮任务 → 回看任务手动完成
 *   → 清理临时知识库全部数据 → 校验基线计数恢复。
 *
 * 用法：node scripts/e2e-learning-loop.mjs
 */
import { spawnSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const BASE = process.env.E2E_BASE || 'http://localhost:8081'
const OPTIONS = JSON.stringify([
  { key: 'A', text: '选项A' },
  { key: 'B', text: '选项B' },
  { key: 'C', text: '选项C' },
  { key: 'D', text: '选项D' },
])
const ZERO_VECTOR = `[${'0,'.repeat(511)}0]`
const STAMP = new Date().toISOString().replace(/[-:T.Z]/g, '').slice(0, 14)
const KB_NAME = `E2E学习闭环-${STAMP}`

function readAdminPassword() {
  if (process.env.ADMIN_PASSWORD) return process.env.ADMIN_PASSWORD
  const env = readFileSync(resolve(ROOT, '.env'), 'utf8')
  const line = env.split(/\r?\n/).find((row) => row.startsWith('ADMIN_PASSWORD='))
  return line ? line.slice('ADMIN_PASSWORD='.length).trim() : ''
}

function sql(query) {
  const result = spawnSync(
    'docker',
    ['exec', '-i', 'kaoyan-rag-db', 'psql', '-q', '-U', 'kaoyan', '-d', 'kaoyan_rag', '-v', 'ON_ERROR_STOP=1', '-tAc', query],
    { encoding: 'utf8' },
  )
  if (result.status !== 0) {
    throw new Error(`psql failed: ${result.stderr || result.stdout}`)
  }
  return result.stdout.trim()
}

const cookies = new Map()
function storeCookies(res) {
  const list = res.headers.getSetCookie ? res.headers.getSetCookie() : []
  for (const raw of list) {
    const pair = raw.split(';')[0]
    const idx = pair.indexOf('=')
    if (idx <= 0) continue
    const name = pair.slice(0, idx).trim()
    const value = pair.slice(idx + 1).trim()
    if (value === '') cookies.delete(name)
    else cookies.set(name, value)
  }
}

async function api(method, path, body) {
  const headers = { Cookie: [...cookies].map(([k, v]) => `${k}=${v}`).join('; ') }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (!['GET', 'HEAD'].includes(method)) {
    const xsrf = cookies.get('XSRF-TOKEN')
    if (xsrf) headers['X-XSRF-TOKEN'] = decodeURIComponent(xsrf)
  }
  const res = await fetch(BASE + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  storeCookies(res)
  const text = await res.text()
  let data = text
  try {
    data = text ? JSON.parse(text) : null
  } catch {
    // 保留原始文本
  }
  return { status: res.status, data }
}

const checks = []
function check(name, ok, detail = '') {
  checks.push({ name, ok: !!ok, detail })
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? `  —— ${detail}` : ''}`)
}

function snapshot() {
  return JSON.parse(
    sql(`SELECT json_build_object(
      'kb', (SELECT count(*) FROM knowledge_base),
      'question', (SELECT count(*) FROM quiz_question),
      'weak', (SELECT count(*) FROM weak_point),
      'quizRecord', (SELECT count(*) FROM quiz_record),
      'analysis', (SELECT count(*) FROM analysis_record),
      'chatSession', (SELECT count(*) FROM chat_session),
      'chatMessage', (SELECT count(*) FROM chat_message),
      'reviewTask', (SELECT count(*) FROM review_task),
      'document', (SELECT count(*) FROM document),
      'chunk', (SELECT count(*) FROM chunk)
    )`),
  )
}

async function main() {
  const baseline = snapshot()
  console.log('基线计数：', JSON.stringify(baseline))
  const password = readAdminPassword()
  if (!password) throw new Error('缺少 ADMIN_PASSWORD（.env 或环境变量）')

  let kbId = null
  try {
    // 1) 登录
    await api('GET', '/api/auth/me')
    const login = await api('POST', '/api/auth/login', { username: 'admin', password })
    check('登录 admin 成功', login.status === 200 && login.data?.username === 'admin', `status=${login.status}`)

    // 2) 建临时知识库
    const created = await api('POST', '/api/knowledge-bases', {
      name: KB_NAME,
      description: '学习闭环端到端验收临时库，跑完即删',
    })
    kbId = created.data?.id
    check('创建临时知识库', created.status === 200 || created.status === 201, `${KB_NAME} id=${kbId}`)
    if (!kbId) throw new Error(`创建知识库失败：${JSON.stringify(created)}`)

    // 3) 准备题目、资料分析与问答记录（真实数据都在临时库里）
    const documentId = Number(
      sql(`INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
           VALUES (${kbId}, '408-计算机网络-数据链路层.md', '/tmp/e2e-learning-loop.md', 'INDEXED')
           RETURNING id`),
    )
    const chunkId = Number(
      sql(`INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
           VALUES (${documentId}, ${kbId}, 0, '408 计算机网络 · 数据链路层 > 5. 介质访问控制\\nCSMA/CD 用于半双工共享式以太网。', '${ZERO_VECTOR}'::vector)
           RETURNING id`),
    )
    const questionIds = []
    for (const stem of ['CSMA/CD 题一：适用于哪种以太网？', 'CSMA/CD 题二：争用期如何计算？', 'CSMA/CD 题三：退避算法属于什么？']) {
      const stemHash = `${randomUUID()}${randomUUID()}`.replace(/-/g, '').slice(0, 64)
      const id = Number(
        sql(`INSERT INTO quiz_question(user_id, knowledge_base_id, source_document_id, source_chunk_id,
              source_file_name, source_excerpt, source_quote, question_type, stem, stem_hash,
              options, correct_option, explanation, tag, chapter_path, prompt_version, subject, chapter)
            VALUES (1, ${kbId}, ${documentId}, ${chunkId}, '408-计算机网络-数据链路层.md', '原文快照', '原文引用',
              'CHOICE', '${stem}', '${stemHash}', '${OPTIONS.replace(/'/g, "''")}'::jsonb,
              'A', '解析', 'CSMA/CD', '408-计算机网络-数据链路层 > 5. 介质访问控制', 'e2e', '计算机网络', '408-计算机网络-数据链路层')
            RETURNING id`),
      )
      questionIds.push(id)
    }
    sql(`INSERT INTO analysis_record(user_id, knowledge_base_id, question_text, external_answer, verdict, summary, items, citations, prompt_version, status)
         VALUES (1, ${kbId}, 'CSMA/CD 用于无线局域网吗？', '外部回答内容至少十个字以上', 'HAS_ERROR', '分析摘要', '[]'::jsonb, '[]'::jsonb, 'e2e', 'PREVIEW')`)
    const sessionId = Number(
      sql(`INSERT INTO chat_session(user_id, knowledge_base_id, title) VALUES (1, ${kbId}, 'CSMA/CD 的退避算法是什么？') RETURNING id`),
    )
    sql(`INSERT INTO chat_message(session_id, role, content, cited_chunks, error) VALUES (${sessionId}, 'USER', 'CSMA/CD 的退避算法是什么？', '[]'::jsonb, FALSE)`)
    sql(`INSERT INTO chat_message(session_id, role, content, cited_chunks, error) VALUES (${sessionId}, 'ASSISTANT', '这是回答', '[]'::jsonb, FALSE)`)
    check('准备临时题库与三类学习行为', questionIds.length === 3, `questions=${questionIds.join(',')}`)

    // 4) 统一学习记录：问答 + 资料分析（刷题还没答）
    const records = await api('GET', `/api/learning/records?knowledgeBaseId=${kbId}&limit=20&offset=0`)
    check(
      '统一学习记录合并问答/资料分析/刷题',
      records.status === 200 &&
        records.data.total === 2 &&
        records.data.counts.chat === 1 &&
        records.data.counts.analysis === 1 &&
        records.data.counts.quiz === 0,
      `total=${records.data?.total} counts=${JSON.stringify(records.data?.counts)}`,
    )
    const overview0 = await api('GET', `/api/learning/overview?knowledgeBaseId=${kbId}`)
    check(
      '初始总览：有记录、无薄弱章节 → 保持学习',
      overview0.data.nextAction?.code === 'KEEP_GOING' && overview0.data.weakChapterCount === 0,
      `nextAction=${overview0.data.nextAction?.code}`,
    )

    // 5) 答错一题 → 刷题记录进入统一学习记录 + 生成薄弱点
    const wrong = await api('POST', `/api/quiz/questions/${questionIds[0]}/answer`, { choice: 'B' })
    check(
      '答错一题（响应无关联任务时 taskProgress 为空）',
      wrong.status === 200 && wrong.data.correct === false && wrong.data.taskProgress == null,
      `correct=${wrong.data?.correct}`,
    )
    const records2 = await api('GET', `/api/learning/records?knowledgeBaseId=${kbId}&limit=20&offset=0`)
    check(
      '刷题作答进入统一学习记录',
      records2.data.total === 3 && records2.data.counts.quiz === 1,
      `total=${records2.data?.total} counts=${JSON.stringify(records2.data?.counts)}`,
    )
    const weak = await api('GET', `/api/learning/weak-chapters?knowledgeBaseId=${kbId}`)
    const chapter = weak.data?.[0]
    check(
      '薄弱点识别：数据链路层判为 WEAK',
      weak.status === 200 && weak.data.length === 1 && chapter.chapter === '数据链路层' && chapter.level === 'WEAK' && chapter.weakScore === 100,
      `chapter=${chapter?.chapter} level=${chapter?.level} score=${chapter?.weakScore} weakTags=${JSON.stringify(chapter?.weakTags?.map((t) => t.tag))}`,
    )
    const overview1 = await api('GET', `/api/learning/overview?knowledgeBaseId=${kbId}`)
    check(
      '总览下一步：有薄弱章节 → 生成复习任务',
      overview1.data.nextAction?.code === 'GENERATE_TASKS' && overview1.data.weakChapterCount === 1,
      `nextAction=${overview1.data.nextAction?.code}`,
    )

    // 6) 生成针对性练习任务
    const generated = await api('POST', '/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 3 })
    const practiceTask = generated.data?.tasks?.[0]
    check(
      '生成针对性练习任务（有题 → PRACTICE，目标 = 当前可练题量 2 道）',
      generated.status === 200 &&
        generated.data.created === 1 &&
        practiceTask?.taskType === 'PRACTICE' &&
        practiceTask?.tag === 'CSMA/CD' &&
        practiceTask?.targetCount === 2,
      `message=${generated.data?.message} title=${practiceTask?.title} target=${practiceTask?.targetCount}`,
    )

    // 7) 学习闭环页「开始专项练习」：按考点定向取题（已答错且未到期的那道不会重复出，队列里剩 2 道新题）
    const practice = await api('GET', `/api/quiz/practice?knowledgeBaseId=${kbId}&tag=${encodeURIComponent('CSMA/CD')}&limit=10`)
    const practiceIds = (practice.data?.items || []).map((item) => item.questionId)
    check(
      '按薄弱考点定向取题返回 2 道可练新题',
      practice.status === 200 &&
        practiceIds.length === 2 &&
        practiceIds.includes(questionIds[1]) &&
        practiceIds.includes(questionIds[2]),
      `ids=${practiceIds.join(',')}`,
    )

    // 8) 答对剩余 2 题 → 任务进度推进并在第 2 道自动完成 + 反馈
    const second = await api('POST', `/api/quiz/questions/${questionIds[1]}/answer`, { choice: 'A' })
    const secondProgress = second.data?.taskProgress
    check(
      '答对第 2 题：任务进度 1/2 未完成',
      second.status === 200 && secondProgress?.completedCount === 1 && secondProgress?.completed === false,
      `progress=${secondProgress?.completedCount}/${secondProgress?.targetCount}`,
    )
    const third = await api('POST', `/api/quiz/questions/${questionIds[2]}/answer`, { choice: 'A' })
    const thirdProgress = third.data?.taskProgress
    check(
      '答对第 3 题：任务自动完成并给出正确率反馈（未到期不涨掌握度）',
      third.status === 200 &&
        thirdProgress?.completed === true &&
        thirdProgress?.completedCount === 2 &&
        /完成 2 道「CSMA\/CD」练习/.test(thirdProgress?.feedback || '') &&
        /答对 2 道/.test(thirdProgress?.feedback || '') &&
        /正确率 100%/.test(thirdProgress?.feedback || '') &&
        /掌握度 0→0/.test(thirdProgress?.feedback || ''),
      `feedback=${thirdProgress?.feedback}`,
    )

    const tasks = await api('GET', `/api/learning/review-tasks?knowledgeBaseId=${kbId}`)
    const doneTask = tasks.data?.items?.find((item) => item.id === practiceTask.id)
    check(
      '任务列表留存完成快照与反馈',
      tasks.data.openCount === 0 &&
        tasks.data.doneCount === 1 &&
        doneTask?.status === 'DONE' &&
        doneTask?.masteryBefore === 0 &&
        doneTask?.masteryAfter === 0 &&
        doneTask?.completedAt != null,
      `mastery ${doneTask?.masteryBefore}→${doneTask?.masteryAfter} feedback=${doneTask?.feedback}`,
    )

    const overview2 = await api('GET', `/api/learning/overview?knowledgeBaseId=${kbId}`)
    check(
      '总览：本周完成 1 个任务、最近完成反馈、下一步仍可迭代',
      overview2.data.doneThisWeek === 1 &&
        overview2.data.doneTaskCount === 1 &&
        overview2.data.openTaskCount === 0 &&
        overview2.data.latestCompletedTask?.feedback?.includes('完成 2 道「CSMA/CD」练习') &&
        overview2.data.nextAction?.code === 'GENERATE_TASKS',
      `doneThisWeek=${overview2.data.doneThisWeek} nextAction=${overview2.data.nextAction?.code}`,
    )

    // 9) 迭代优化：模拟次日到期后生成新一轮练习任务，答对后掌握度 0→1
    sql(`UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 hour'
         WHERE user_id = 1 AND knowledge_base_id = ${kbId} AND tag = 'CSMA/CD'`)
    const roundTwo = await api('POST', '/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 1 })
    const nextTask = roundTwo.data?.tasks?.[0]
    check(
      '迭代：次日到期后为同一薄弱点生成新一轮练习任务',
      roundTwo.data?.created === 1 &&
        nextTask &&
        nextTask.id !== practiceTask.id &&
        nextTask.taskType === 'PRACTICE' &&
        nextTask.tag === 'CSMA/CD' &&
        nextTask.targetCount === 1,
      `newTaskId=${nextTask?.id} title=${nextTask?.title} target=${nextTask?.targetCount}`,
    )
    const duePractice = await api('GET', `/api/quiz/practice?knowledgeBaseId=${kbId}&tag=${encodeURIComponent('CSMA/CD')}&limit=10`)
    const dueIds = (duePractice.data?.items || []).map((item) => item.questionId)
    check(
      '到期复习队列返回 1 道到期题',
      duePractice.status === 200 && dueIds.length === 1 && dueIds[0] === questionIds[2],
      `ids=${dueIds.join(',')}`,
    )
    const dueAnswer = await api('POST', `/api/quiz/questions/${questionIds[2]}/answer`, { choice: 'A' })
    check(
      '完成第二轮任务：掌握度 0→1',
      dueAnswer.status === 200 &&
        dueAnswer.data.mastery === 1 &&
        dueAnswer.data.taskProgress?.completed === true &&
        /掌握度 0→1/.test(dueAnswer.data.taskProgress?.feedback || ''),
      `mastery=${dueAnswer.data?.mastery} feedback=${dueAnswer.data?.taskProgress?.feedback}`,
    )

    // 10) 无题薄弱点 → 回看任务（REVIEW）手动完成
    sql(`INSERT INTO weak_point(user_id, knowledge_base_id, tag, chapter_path, mastery, correct_count, wrong_count, last_answered_at, next_review_at, updated_at)
         VALUES (1, ${kbId}, '差错控制', '408-计算机网络-数据链路层 > 3. 差错控制', 0, 0, 2, NOW(), NOW(), NOW())`)
    const reviewGen = await api('POST', '/api/learning/review-tasks/generate', { knowledgeBaseId: kbId, count: 5 })
    const reviewTask = (reviewGen.data?.tasks || []).find((item) => item.taskType === 'REVIEW')
    check(
      '无对应题目的薄弱点生成回看任务（REVIEW）',
      !!reviewTask && reviewTask.tag === '差错控制' && reviewTask.targetCount === 1,
      `created=${reviewGen.data?.created} title=${reviewTask?.title}`,
    )
    const completedReview = await api('POST', `/api/learning/review-tasks/${reviewTask.id}/complete`)
    check(
      '回看任务手动完成并给出反馈',
      completedReview.status === 200 &&
        completedReview.data.status === 'DONE' &&
        /已回看「差错控制」/.test(completedReview.data.feedback || ''),
      `feedback=${completedReview.data?.feedback}`,
    )
    const overview3 = await api('GET', `/api/learning/overview?knowledgeBaseId=${kbId}`)
    check(
      '总览：本周完成 3 个任务（练习 + 第二轮 + 回看）',
      overview3.data.doneThisWeek === 3 && overview3.data.latestCompletedTask?.taskType === 'REVIEW',
      `doneThisWeek=${overview3.data.doneThisWeek} latest=${overview3.data.latestCompletedTask?.title}`,
    )
  } finally {
    // 11) 清理测试数据：只删临时知识库及其关联数据，不触碰任何既有数据
    if (kbId) {
      try {
        sql(`DELETE FROM review_task WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM weak_point WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM quiz_record WHERE knowledge_base_id = ${kbId} OR question_id IN (SELECT id FROM quiz_question WHERE knowledge_base_id = ${kbId})`)
        sql(`DELETE FROM quiz_question WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM analysis_record WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM chat_message WHERE session_id IN (SELECT id FROM chat_session WHERE knowledge_base_id = ${kbId})`)
        sql(`DELETE FROM chat_session WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM chunk WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM document WHERE knowledge_base_id = ${kbId}`)
        sql(`DELETE FROM knowledge_base WHERE id = ${kbId}`)
        console.log(`已清理临时知识库 #${kbId}（${KB_NAME}）的全部测试数据`)
      } catch (e) {
        console.error('清理测试数据失败：', e.message)
        checks.push({ name: '清理测试数据', ok: false, detail: e.message })
      }
    }
  }

  const after = snapshot()
  console.log('清理后计数：', JSON.stringify(after))
  check('清理后基线计数完全恢复', JSON.stringify(after) === JSON.stringify(baseline), `baseline=${JSON.stringify(baseline)}`)

  const failed = checks.filter((item) => !item.ok)
  console.log(`\n结果：${checks.length - failed.length}/${checks.length} 项通过`)
  if (failed.length) {
    console.log('失败项：')
    for (const item of failed) console.log(` - ${item.name} ${item.detail}`)
    process.exitCode = 1
  }
}

main().catch((e) => {
  console.error('E2E 执行异常：', e)
  process.exitCode = 1
})
