/**
 * F15 AI 同步问答基线：30 并发，默认 60s。
 *
 * 验收口径（BACKLOG Sprint 4）：P95 < 5s，错误率 < 1%。
 * 每个请求都是唯一问题，避免命中问答缓存；应答内容由 mock-llm 固定延迟生成，
 * 因此这里量的是「检索 + 会话落库 + 模型调用编排」的后端能力，不是厂商速度。
 */
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, authHeaders, setupContext, uniqueQuestion } from './lib.js';

export const options = {
    scenarios: {
        chat: {
            executor: 'constant-vus',
            vus: Number(__ENV.CHAT_VUS || 30),
            duration: __ENV.DURATION || '60s',
        },
    },
    thresholds: {
        http_req_failed: ['rate<0.01'],
        http_req_duration: ['p(95)<5000'],
    },
};

export function setup() {
    return setupContext();
}

export default function chat(context) {
    const response = http.post(
        `${BASE_URL}/api/knowledge-bases/${context.kbId}/chat`,
        JSON.stringify({ question: uniqueQuestion(), sessionId: null, modelProfileId: null }),
        {
            headers: authHeaders(context),
            timeout: '90s',
            tags: { name: 'POST /chat' },
        });
    check(response, {
        'chat 200': (r) => r.status === 200,
        'chat 有回答': (r) => {
            const body = r.json();
            return body && typeof body.answer === 'string' && body.answer.length > 0;
        },
    });
}
