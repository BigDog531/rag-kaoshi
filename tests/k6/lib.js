import http from 'k6/http';
import { fail } from 'k6';

export const BASE_URL = __ENV.BASE_URL || 'http://nginx';
export const KB_NAME = __ENV.LOADTEST_KB_NAME || 'F15 压测知识库';
export const USER = __ENV.LOADTEST_USER || 'loadtest';
export const PASSWORD = __ENV.LOADTEST_PASSWORD || 'loadtest-pass-2026';

/** 真实 408 题目：既能把检索打到阈值以上，也能让同步问答真的进入大模型调用。 */
export const QUERIES = [
    'IP 数据报的分片与重组过程是怎样的？',
    '路由器的分组转发流程是什么？',
    '什么是 NAT？它如何工作？',
    '子网掩码和 CIDR 如何计算？',
    'ARP 协议的作用是什么？',
    '数据链路层的帧定界有哪几种方法？',
    'CSMA/CD 的退避算法如何计算？',
    '以太网交换机如何学习 MAC 地址表？',
];

/**
 * 登录一次，把会话 Cookie 与 CSRF token 取成字符串。
 * k6 的 Cookie Jar 不跨 VU 共享，setup 的返回值才是 VU 之间共享的数据，
 * 所以这里显式把两个 Cookie 拼进请求头，每个 VU 直接用。
 */
export function login() {
    const response = http.post(`${BASE_URL}/api/auth/login`,
        JSON.stringify({ username: USER, password: PASSWORD }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } });
    if (response.status !== 200) {
        fail(`压测账号登录失败：HTTP ${response.status} ${String(response.body).slice(0, 200)}`);
    }
    const session = response.cookies.RAG_SESSION?.[0]?.value;
    const xsrf = response.cookies['XSRF-TOKEN']?.[0]?.value;
    if (!session || !xsrf) {
        fail('登录响应缺少 RAG_SESSION 或 XSRF-TOKEN Cookie');
    }
    return { session, xsrf };
}

export function authHeaders(context, json = true) {
    const headers = {
        Cookie: `RAG_SESSION=${context.session}; XSRF-TOKEN=${context.xsrf}`,
        'X-XSRF-TOKEN': context.xsrf,
    };
    if (json) {
        headers['Content-Type'] = 'application/json';
    }
    return headers;
}

/** 所有脚本共用：找到压测知识库，返回 { session, xsrf, kbId }。 */
export function setupContext() {
    const context = login();
    const response = http.get(`${BASE_URL}/api/knowledge-bases`, {
        headers: authHeaders(context, false),
        tags: { name: 'setup-kb-list' },
    });
    if (response.status !== 200) {
        fail(`读取知识库失败：HTTP ${response.status} ${String(response.body).slice(0, 200)}`);
    }
    const kb = response.json().find((item) => item.name === KB_NAME);
    if (!kb) {
        fail(`找不到压测知识库「${KB_NAME}」，请先运行 seed`);
    }
    return { ...context, kbId: kb.id };
}

/** 加一个不影响题意的唯一后缀，避免命中问答缓存（压测栈本身也关了缓存）。 */
export function uniqueQuestion() {
    const base = QUERIES[(__VU + __ITER) % QUERIES.length];
    return `${base}【压测 V${__VU}-${__ITER}】`;
}
