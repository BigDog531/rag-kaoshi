/**
 * F15 稳定性：5 分钟混合负载（20 列表 + 20 检索 + 5 同步问答）。
 *
 * 目的不是再刷一次峰值，而是看「持续跑」时内存、连接池、缓存是否单调增长。
 * 外部同时用 docker stats 采样容器内存，合并写进 docs/压测报告.md。
 */
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, authHeaders, setupContext, uniqueQuestion, QUERIES } from './lib.js';

export const options = {
    scenarios: {
        list: {
            executor: 'constant-vus',
            exec: 'listKnowledgeBases',
            vus: Number(__ENV.LIST_VUS || 20),
            duration: __ENV.DURATION || '5m',
        },
        search: {
            executor: 'constant-vus',
            exec: 'searchKnowledgeBase',
            vus: Number(__ENV.SEARCH_VUS || 20),
            duration: __ENV.DURATION || '5m',
        },
        chat: {
            executor: 'constant-vus',
            exec: 'chat',
            vus: Number(__ENV.CHAT_VUS || 5),
            duration: __ENV.DURATION || '5m',
        },
    },
    thresholds: {
        'http_req_failed{scenario:list}': ['rate<0.01'],
        'http_req_failed{scenario:search}': ['rate<0.01'],
        'http_req_failed{scenario:chat}': ['rate<0.01'],
        'http_req_duration{scenario:chat}': ['p(95)<5000'],
    },
};

export function setup() {
    return setupContext();
}

export function listKnowledgeBases(context) {
    const response = http.get(`${BASE_URL}/api/knowledge-bases`, {
        headers: authHeaders(context, false),
        tags: { name: 'GET /api/knowledge-bases' },
    });
    check(response, { 'list 200': (r) => r.status === 200 });
}

export function searchKnowledgeBase(context) {
    const response = http.post(
        `${BASE_URL}/api/knowledge-bases/${context.kbId}/search`,
        JSON.stringify({ query: QUERIES[__ITER % QUERIES.length], topK: 8 }),
        { headers: authHeaders(context), tags: { name: 'POST /search' } });
    check(response, { 'search 200': (r) => r.status === 200 });
}

export function chat(context) {
    const response = http.post(
        `${BASE_URL}/api/knowledge-bases/${context.kbId}/chat`,
        JSON.stringify({ question: uniqueQuestion(), sessionId: null, modelProfileId: null }),
        { headers: authHeaders(context), timeout: '90s', tags: { name: 'POST /chat' } });
    check(response, { 'chat 200': (r) => r.status === 200 });
}
