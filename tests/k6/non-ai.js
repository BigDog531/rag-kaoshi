/**
 * F15 非 AI 接口基线：100 并发（50 列表 + 50 检索），默认 60s。
 *
 * 验收口径（BACKLOG Sprint 4）：P95 < 500ms，错误率 < 1%。
 * 检索走本地 bge-small ONNX + pgvector，是最容易先撞墙的路径，所以单独成一个场景，
 * 方便从 summary 里区分「读列表慢」还是「检索慢」。
 */
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, authHeaders, setupContext, QUERIES } from './lib.js';

export const options = {
    scenarios: {
        list: {
            executor: 'constant-vus',
            exec: 'listKnowledgeBases',
            vus: Number(__ENV.LIST_VUS || 50),
            duration: __ENV.DURATION || '60s',
        },
        search: {
            executor: 'constant-vus',
            exec: 'searchKnowledgeBase',
            vus: Number(__ENV.SEARCH_VUS || 50),
            duration: __ENV.DURATION || '60s',
        },
    },
    thresholds: {
        'http_req_failed{scenario:list}': ['rate<0.01'],
        'http_req_failed{scenario:search}': ['rate<0.01'],
        'http_req_duration{scenario:list}': ['p(95)<500'],
        'http_req_duration{scenario:search}': ['p(95)<500'],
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
    const payload = JSON.stringify({
        query: QUERIES[__ITER % QUERIES.length],
        topK: 8,
    });
    const response = http.post(
        `${BASE_URL}/api/knowledge-bases/${context.kbId}/search`,
        payload,
        { headers: authHeaders(context), tags: { name: 'POST /search' } });
    check(response, {
        'search 200': (r) => r.status === 200,
        'search 非空': (r) => Array.isArray(r.json()) && r.json().length > 0,
    });
}
