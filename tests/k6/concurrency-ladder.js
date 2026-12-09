/**
 * F15 并发阶梯：同一组问答按 1 / 5 / 10 / 30 并发逐档跑，输出每档的延迟与吞吐。
 *
 * 为什么单独写：单点压测只能证明「某个并发下没塌」，阶梯才能回答
 * 「低并发延迟多少、高并发延迟涨多少、从哪一档开始排队或拒绝」。
 * 场景串行执行（startTime 错开），避免不同档位互相抢 CPU 污染结果。
 *
 * 用法：
 *   k6 run -e LEVELS=1,5,10,30 -e DURATION=20 -e GAP=5 /scripts/concurrency-ladder.js
 * 真模型对照：
 *   k6 run -e LEVELS=1,3,5 -e DURATION=30 -e LOADTEST_USER=admin \
 *          -e LOADTEST_PASSWORD=*** -e LOADTEST_KB_NAME=四大件 /scripts/concurrency-ladder.js
 */
import http from 'k6/http';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';
import { BASE_URL, authHeaders, setupContext, uniqueQuestion } from './lib.js';

const LEVELS = (__ENV.LEVELS || '1,5,10,30')
    .split(',')
    .map((value) => Number(value.trim()))
    .filter((value) => Number.isInteger(value) && value > 0);
const DURATION_SECONDS = Number.parseInt(__ENV.DURATION || '20', 10);
const GAP_SECONDS = Number.parseInt(__ENV.GAP || '5', 10);

if (LEVELS.length === 0) {
    throw new Error('LEVELS 至少需要一个正整数，例如 LEVELS=1,5,10,30');
}

const scenarios = {};
LEVELS.forEach((vus, index) => {
    scenarios[`vus${vus}`] = {
        executor: 'constant-vus',
        exec: 'chat',
        vus,
        duration: `${DURATION_SECONDS}s`,
        startTime: `${index * (DURATION_SECONDS + GAP_SECONDS)}s`,
    };
});

const durations = {};
const requests = {};
const failures = {};
LEVELS.forEach((vus) => {
    durations[vus] = new Trend(`ladder_duration_vus_${vus}`, true);
    requests[vus] = new Counter(`ladder_requests_vus_${vus}`);
    failures[vus] = new Counter(`ladder_failures_vus_${vus}`);
});

export const options = { scenarios };

export function setup() {
    return setupContext();
}

export function chat(context) {
    const level = Number(exec.scenario.name.replace('vus', ''));
    const response = http.post(
        `${BASE_URL}/api/knowledge-bases/${context.kbId}/chat`,
        JSON.stringify({ question: uniqueQuestion(), sessionId: null, modelProfileId: null }),
        {
            headers: authHeaders(context),
            timeout: '120s',
            tags: { name: 'POST /chat' },
        });

    requests[level]?.add(1);
    durations[level]?.add(response.timings.duration);

    let ok = response.status === 200;
    if (ok) {
        try {
            const body = response.json();
            ok = body && typeof body.answer === 'string' && body.answer.length > 0;
        }
        catch {
            ok = false;
        }
    }
    if (!ok) {
        failures[level]?.add(1);
    }
}
