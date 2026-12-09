/**
 * F15 压测用 Mock 大模型（OpenAI 兼容最小实现）。
 *
 * 为什么单独做一个：压测要的是后端链路（检索 + 会话落库 + SSE 转发）的吞吐，
 * 不是 DeepSeek 的额度与网络抖动。这个服务只实现 /chat/completions：
 * - 非流式：返回 choices[0].message.content 与 usage，供保存档案时的连通性探活；
 * - 流式：按 SSE 逐帧吐 delta，最后一帧带 usage，完全照 OpenAI 协议。
 *
 * 延迟用环境变量控制，用来模拟真实模型的首 token 等待；
 * 生产代码零改动，只有压测栈把它注册成模型档案的 baseUrl。
 */
import http from 'node:http';

const PORT = Number(process.env.MOCK_LLM_PORT || 9999);
const FIRST_TOKEN_MS = Number(process.env.MOCK_LLM_FIRST_TOKEN_MS || 300);
const CHUNK_INTERVAL_MS = Number(process.env.MOCK_LLM_CHUNK_INTERVAL_MS || 40);
const CHUNK_CHARS = Number(process.env.MOCK_LLM_CHUNK_CHARS || 24);
const MODEL = process.env.MOCK_LLM_MODEL || 'mock-chat';

const ANSWER = process.env.MOCK_LLM_ANSWER ||
    '根据检索到的资料：IP 数据报在网络层传输时，若长度超过链路 MTU，' +
    '会被拆成若干分片，每片带相同的标识、偏移量与 MF 标志，' +
    '目的主机依据偏移量重组，偏移量以 8 字节为单位。';

function sendJson(res, status, payload) {
    const body = JSON.stringify(payload);
    res.writeHead(status, {
        'Content-Type': 'application/json; charset=utf-8',
        'Content-Length': Buffer.byteLength(body),
    });
    res.end(body);
}

function readBody(req) {
    return new Promise((resolve, reject) => {
        const chunks = [];
        req.on('data', (chunk) => chunks.push(chunk));
        req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
        req.on('error', reject);
    });
}

function usage(promptChars, answer) {
    // 中文按 1 字≈1 token 粗算即可；压测只关心字段存在且非空
    const prompt = Math.max(1, promptChars);
    const completion = Math.max(1, [...answer].length);
    return { prompt_tokens: prompt, completion_tokens: completion, total_tokens: prompt + completion };
}

function completion(answer, promptChars) {
    return {
        id: `chatcmpl-mock-${Date.now()}`,
        object: 'chat.completion',
        created: Math.floor(Date.now() / 1000),
        model: MODEL,
        choices: [{
            index: 0,
            message: { role: 'assistant', content: answer },
            finish_reason: 'stop',
        }],
        usage: usage(promptChars, answer),
    };
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function streamAnswer(req, res, answer, promptChars) {
    res.writeHead(200, {
        'Content-Type': 'text/event-stream; charset=utf-8',
        'Cache-Control': 'no-cache',
        Connection: 'keep-alive',
        'X-Accel-Buffering': 'no',
    });
    res.flushHeaders?.();

    let closed = false;
    req.on('close', () => { closed = true; });

    const frame = (payload) => {
        if (closed || res.writableEnded) {
            return false;
        }
        res.write(`data: ${JSON.stringify(payload)}\n\n`);
        return true;
    };
    const base = {
        id: `chatcmpl-mock-${Date.now()}`,
        object: 'chat.completion.chunk',
        created: Math.floor(Date.now() / 1000),
        model: MODEL,
    };

    await sleep(FIRST_TOKEN_MS);
    if (closed) {
        res.end();
        return;
    }
    frame({ ...base, choices: [{ index: 0, delta: { role: 'assistant' }, finish_reason: null }] });

    const chars = [...answer];
    for (let i = 0; i < chars.length; i += CHUNK_CHARS) {
        if (closed) {
            break;
        }
        const delta = chars.slice(i, i + CHUNK_CHARS).join('');
        frame({ ...base, choices: [{ index: 0, delta: { content: delta }, finish_reason: null }] });
        await sleep(CHUNK_INTERVAL_MS);
    }

    if (!closed) {
        frame({ ...base, choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
        // OpenAI 流式 usage 帧：choices 为空数组，只带 usage
        frame({ ...base, choices: [], usage: usage(promptChars, answer) });
        res.write('data: [DONE]\n\n');
    }
    res.end();
}

const server = http.createServer(async (req, res) => {
    if (req.method === 'GET' && (req.url === '/health' || req.url === '/healthz')) {
        return sendJson(res, 200, { status: 'ok', model: MODEL });
    }
    if (req.method !== 'POST' || !req.url.endsWith('/chat/completions')) {
        return sendJson(res, 404, { error: { message: 'not found' } });
    }

    const auth = req.headers.authorization || '';
    if (!auth.startsWith('Bearer ')) {
        return sendJson(res, 401, { error: { message: 'missing api key' } });
    }

    let body;
    try {
        body = JSON.parse(await readBody(req));
    }
    catch {
        return sendJson(res, 400, { error: { message: 'invalid json' } });
    }
    if (!Array.isArray(body.messages) || body.messages.length === 0) {
        return sendJson(res, 400, { error: { message: 'messages is required' } });
    }

    const promptChars = body.messages.reduce((sum, m) => sum + String(m.content || '').length, 0);
    // 连通性探活只要求 "有 choices"，回一个字的答案，别把日志和带宽浪费在 ping 上
    const maxTokens = Number(body.max_tokens || 0);
    const answer = maxTokens > 0 && maxTokens <= 2 ? 'ok' : ANSWER;

    if (body.stream === true) {
        return streamAnswer(req, res, answer, promptChars);
    }
    await sleep(FIRST_TOKEN_MS);
    return sendJson(res, 200, completion(answer, promptChars));
});

server.listen(PORT, '0.0.0.0', () => {
    console.log(`mock-llm listening on :${PORT} firstToken=${FIRST_TOKEN_MS}ms chunk=${CHUNK_INTERVAL_MS}ms`);
});
