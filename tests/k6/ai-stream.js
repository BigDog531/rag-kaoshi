/**
 * F15 SSE 容量探针：30 并发流式问答，默认 30s。
 *
 * 第一次跑（core=2 / max=4 / queue=20）时有 93.8% 的请求在建流前被 503 拒绝；
 * 调成 core=8 / max=32 / queue=8 后复跑，用同一脚本验证「30 并发不再被拒」。
 * 这个脚本不设「必须通过」的阈值：容量边界是测出来的，不是先写死的。
 */
import http from 'k6/http';
import { Counter } from 'k6/metrics';
import { BASE_URL, authHeaders, setupContext, uniqueQuestion } from './lib.js';

const streamOk = new Counter('stream_ok');
const streamRejected = new Counter('stream_rejected');
const streamFailed = new Counter('stream_failed');

export const options = {
    scenarios: {
        stream: {
            executor: 'constant-vus',
            vus: Number(__ENV.STREAM_VUS || 30),
            duration: __ENV.DURATION || '30s',
        },
    },
};

export function setup() {
    return setupContext();
}

export default function stream(context) {
    const response = http.post(
        `${BASE_URL}/api/knowledge-bases/${context.kbId}/chat/stream`,
        JSON.stringify({ question: uniqueQuestion(), sessionId: null, modelProfileId: null }),
        {
            headers: { ...authHeaders(context), Accept: 'text/event-stream' },
            timeout: '120s',
            tags: { name: 'POST /chat/stream' },
        });

    if (response.status === 503) {
        streamRejected.add(1);
        return;
    }
    if (response.status === 200 && String(response.body).includes('event:done')) {
        streamOk.add(1);
        return;
    }
    streamFailed.add(1);
}
