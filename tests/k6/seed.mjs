/**
 * F15 压测数据准备（幂等）。
 *
 * 流程：管理员登录 → 确保压测用户存在 → 登录压测用户 → 确保知识库存在
 *      → 上传指定 Markdown → 等索引进度到 INDEXED → 建 mock 模型档案并设为默认
 *      → 把 kbId 等状态写到 /out/state.json。
 *
 * 为什么用 Node 脚本而不是在 k6 里做：数据准备有轮询和 multipart，放在 k6 里
 * 会把 setup 逻辑与压测逻辑缠在一起；失败时也不容易区分「数据没准备好」和「压测不达标」。
 */
import { readdir, readFile, mkdir, writeFile } from 'node:fs/promises';
import path from 'node:path';

const BASE_URL = process.env.BASE_URL || 'http://nginx';
const ADMIN_USERNAME = process.env.ADMIN_USERNAME || 'admin';
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || '';
const USER = process.env.LOADTEST_USER || 'loadtest';
const PASSWORD = process.env.LOADTEST_PASSWORD || 'loadtest-pass-2026';
const KB_NAME = process.env.LOADTEST_KB_NAME || 'F15 压测知识库';
const KNOWLEDGE_DIR = process.env.KNOWLEDGE_DIR || '/knowledge';
const OUT_DIR = process.env.OUT_DIR || '/out';
const MOCK_BASE_URL = process.env.MOCK_LLM_BASE_URL || 'http://mock-llm:9999';
const MOCK_MODEL = process.env.MOCK_LLM_MODEL || 'mock-chat';
const PROFILE_NAME = process.env.MOCK_PROFILE_NAME || 'F15 mock 模型';
const FILES = (process.env.KNOWLEDGE_FILES || '408-计算机网络-网络层.md,408-计算机网络-数据链路层.md')
    .split(',').map((s) => s.trim()).filter(Boolean);

class Session {
    constructor() {
        this.cookies = new Map();
    }

    absorb(response) {
        for (const raw of response.headers.getSetCookie()) {
            const pair = raw.split(';', 1)[0];
            const index = pair.indexOf('=');
            if (index > 0) {
                this.cookies.set(pair.slice(0, index).trim(), pair.slice(index + 1).trim());
            }
        }
    }

    header() {
        return [...this.cookies.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
    }

    xsrf() {
        return this.cookies.get('XSRF-TOKEN') || '';
    }
}

function log(message) {
    console.log(`[seed] ${message}`);
}

async function request(session, method, pathName, options = {}) {
    const headers = { ...(options.headers || {}) };
    if (session.cookies.size > 0) {
        headers.Cookie = session.header();
        if (method !== 'GET') {
            headers['X-XSRF-TOKEN'] = session.xsrf();
        }
    }
    if (options.json !== undefined) {
        headers['Content-Type'] = 'application/json';
    }
    const response = await fetch(`${BASE_URL}${pathName}`, {
        method,
        headers,
        body: options.json !== undefined ? JSON.stringify(options.json) : options.body,
    });
    session.absorb(response);
    return response;
}

async function expectJson(response, action, allowed = [200]) {
    const text = await response.text();
    if (!allowed.includes(response.status)) {
        throw new Error(`${action} 失败：HTTP ${response.status} ${text.slice(0, 300)}`);
    }
    return text ? JSON.parse(text) : null;
}

async function login(username, password) {
    const session = new Session();
    const response = await request(session, 'POST', '/api/auth/login', {
        json: { username, password },
    });
    await expectJson(response, `登录 ${username}`);
    return session;
}

/** 容器刚起来时 Tomcat 还没监听，登录会直接 fetch 失败；给后端 90 秒启动窗口。 */
async function loginWithRetry(username, password, attempts = 45) {
    let lastError;
    for (let attempt = 1; attempt <= attempts; attempt++) {
        try {
            return await login(username, password);
        }
        catch (error) {
            lastError = error;
            if (attempt === 1 || attempt % 5 === 0) {
                log(`等待后端就绪（${attempt}/${attempts}）：${error.message}`);
            }
            await new Promise((resolve) => setTimeout(resolve, 2000));
        }
    }
    throw lastError;
}

async function ensureUser(adminSession) {
    const users = await expectJson(
        await request(adminSession, 'GET', '/api/admin/users'), '读取用户列表');
    const existing = users.find((u) => u.username === USER);
    if (existing) {
        await expectJson(
            await request(adminSession, 'PUT', `/api/admin/users/${existing.id}/password`,
                { json: { password: PASSWORD } }),
            '重置压测用户密码', [204]);
        log(`用户 ${USER} 已存在，密码已重置`);
        return;
    }
    await expectJson(
        await request(adminSession, 'POST', '/api/admin/users',
            { json: { username: USER, password: PASSWORD, displayName: 'F15 压测账号' } }),
        '创建压测用户', [201]);
    log(`用户 ${USER} 已创建`);
}

async function ensureKb(session) {
    const kbs = await expectJson(
        await request(session, 'GET', '/api/knowledge-bases'), '读取知识库列表');
    const existing = kbs.find((kb) => kb.name === KB_NAME);
    if (existing) {
        log(`知识库已存在：${existing.id}`);
        return existing.id;
    }
    const created = await expectJson(
        await request(session, 'POST', '/api/knowledge-bases',
            { json: { name: KB_NAME, description: 'F15 压测专用，可随时删除' } }),
        '创建知识库', [201]);
    log(`知识库已创建：${created.id}`);
    return created.id;
}

async function upload(session, kbId) {
    const names = (await readdir(KNOWLEDGE_DIR)).filter((name) => FILES.includes(name));
    if (names.length !== FILES.length) {
        throw new Error(`知识库目录缺少文件：需要 ${FILES.join(', ')}，实际 ${names.join(', ')}`);
    }
    const documentIds = [];
    for (const name of names) {
        const bytes = await readFile(path.join(KNOWLEDGE_DIR, name));
        const form = new FormData();
        form.append('file', new Blob([bytes], { type: 'text/markdown' }), name);
        const response = await request(session, 'POST', `/api/knowledge-bases/${kbId}/documents`, { body: form });
        const body = await expectJson(response, `上传 ${name}`, [200, 201]);
        log(`上传 ${name} → documentId=${body.documentId} status=${body.status} duplicate=${body.duplicate}`);
        documentIds.push(body.documentId);
    }
    return documentIds;
}

async function waitIndexed(session, documentIds) {
    const deadline = Date.now() + 240_000;
    const pending = new Set(documentIds);
    while (pending.size > 0) {
        if (Date.now() > deadline) {
            throw new Error(`等待索引超时，未完成：${[...pending].join(',')}`);
        }
        for (const id of [...pending]) {
            const status = await expectJson(
                await request(session, 'GET', `/api/documents/${id}`), `查询文档 ${id}`);
            if (status.status === 'INDEXED') {
                log(`文档 ${id} 索引完成，chunks=${status.chunkCount}`);
                pending.delete(id);
            }
            else if (status.status === 'FAILED') {
                throw new Error(`文档 ${id} 索引失败：${status.errorMessage}`);
            }
        }
        if (pending.size > 0) {
            await new Promise((resolve) => setTimeout(resolve, 1000));
        }
    }
}

async function ensureProfile(session) {
    const profiles = await expectJson(
        await request(session, 'GET', '/api/llm/models'), '读取模型档案');
    let profile = profiles.find((item) => item.name === PROFILE_NAME);
    if (!profile) {
        profile = await expectJson(
            await request(session, 'POST', '/api/llm/models', {
                json: {
                    name: PROFILE_NAME,
                    provider: 'openai-compatible',
                    baseUrl: MOCK_BASE_URL,
                    model: MOCK_MODEL,
                    apiKey: 'loadtest-mock-key',
                    inputPrice: 0,
                    outputPrice: 0,
                },
            }),
            '创建 mock 模型档案', [201]);
        log(`模型档案已创建：${profile.id}`);
    }
    else {
        log(`模型档案已存在：${profile.id}`);
    }
    if (!profile.isDefault) {
        await expectJson(
            await request(session, 'PUT', `/api/llm/models/${profile.id}/default`),
            '设置默认模型');
        log(`模型档案 ${profile.id} 已设为默认`);
    }
    return profile.id;
}

async function main() {
    if (!ADMIN_PASSWORD) {
        throw new Error('缺少 ADMIN_PASSWORD，无法初始化压测账号');
    }
    log(`目标 ${BASE_URL}`);

    const adminSession = await loginWithRetry(ADMIN_USERNAME, ADMIN_PASSWORD);
    log('管理员登录成功');
    await ensureUser(adminSession);

    const session = await login(USER, PASSWORD);
    log(`压测用户 ${USER} 登录成功`);

    const kbId = await ensureKb(session);
    const documentIds = await upload(session, kbId);
    await waitIndexed(session, documentIds);
    const profileId = await ensureProfile(session);

    await mkdir(OUT_DIR, { recursive: true });
    const state = { kbId, kbName: KB_NAME, documentIds, profileId, generatedAt: new Date().toISOString() };
    await writeFile(path.join(OUT_DIR, 'state.json'), JSON.stringify(state, null, 2), 'utf8');
    log(`完成：${JSON.stringify(state)}`);
}

main().catch((error) => {
    console.error(`[seed] 失败：${error.message}`);
    process.exit(1);
});
