import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { AddressInfo } from 'node:net';
import { createGateway } from '../src/server.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { issuer, jwtSecret, token } from './helpers.js';
import {
  computeContextMetrics,
  estimateContentTokens,
  offloadImagesInMessages,
  IMAGE_OFFLOAD_PLACEHOLDER,
  type ContextMessage
} from '../src/context/ContextManager.js';
import type { ChatRequest, EventType, UserClaims } from '../src/types.js';

const JWT = { secret: jwtSecret, issuer };

// Minimal valid 1x1 red PNG (68 bytes)
const TINY_PNG = Buffer.from(
  '89504e470d0a1a0a0000000d4948445200000001000000010802000000907753de0000000c49444154789c63f8cfc000000301010018dd8db00000000049454e44ae426082',
  'hex'
);

function sseFrames(frames: unknown[]): Response {
  return new Response(frames.map(f => `data: ${JSON.stringify(f)}\n\n`).join('') + 'data: [DONE]\n\n', {
    status: 200,
    headers: { 'Content-Type': 'text/event-stream' }
  });
}

function parseSseEvents(raw: string): Array<{ event: string; data: Record<string, unknown> }> {
  const events: Array<{ event: string; data: Record<string, unknown> }> = [];
  for (const block of raw.split('\n\n')) {
    const lines = block.split('\n').filter(l => l && !l.startsWith(':'));
    const ev = lines.find(l => l.startsWith('event:'))?.slice(6).trim();
    const dataLine = lines.find(l => l.startsWith('data:'))?.slice(5).trim();
    if (ev && dataLine) events.push({ event: ev, data: JSON.parse(dataLine) as Record<string, unknown> });
  }
  return events;
}

function makeClaims(sessionId: string): UserClaims {
  return { userId: 'u1', deptId: 'd1', roleIds: [1], sessionId, traceId: 'tr1', iat: 1, exp: 9999999999, iss: issuer };
}

function baseRequest(overrides: Partial<ChatRequest> = {}): ChatRequest {
  return {
    prompt: 'hello',
    inputFiles: [],
    mainAgent: { model: 'deepseek-chat', contextWindow: 131072 },
    authorizedSkills: [],
    authorizedMcpServers: [],
    authorizedSubagents: [],
    executionMode: 'WORKSPACE_WRITE',
    ...overrides
  };
}

test('Phase 14: Parallel tool execution runs concurrent-safe tools in parallel while preserving exact tool_call_id order', async t => {
  const root = await mkdtemp(join(tmpdir(), 'p14-parallel-'));
  const provider = new LocalIsolatedSandboxProvider({ root });
  const sandbox = await provider.create('u1', 's-parallel');
  await sandbox.writeFile('/workspace/a.txt', 'alpha');
  await sandbox.writeFile('/workspace/b.txt', 'beta');
  await sandbox.writeFile('/workspace/c.txt', 'gamma');

  let activeReads = 0;
  let maxConcurrentReads = 0;
  const origReadFile = sandbox.readFile.bind(sandbox);
  sandbox.readFile = async (path: string) => {
    activeReads++;
    maxConcurrentReads = Math.max(maxConcurrentReads, activeReads);
    await new Promise(resolve => setTimeout(resolve, 60));
    try { return await origReadFile(path); }
    finally { activeReads--; }
  };

  let turn = 0;
  let capturedToolMessages: Array<{ tool_call_id?: string; content?: string }> = [];
  t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
    const body = JSON.parse(String(init.body));
    turn++;
    if (turn === 1) {
      return sseFrames([{
        choices: [{
          delta: {
            tool_calls: [
              { index: 0, id: 'call_a', function: { name: 'file_read', arguments: '{"path":"/workspace/a.txt"}' } },
              { index: 1, id: 'call_b', function: { name: 'file_read', arguments: '{"path":"/workspace/b.txt"}' } },
              { index: 2, id: 'call_c', function: { name: 'file_read', arguments: '{"path":"/workspace/c.txt"}' } }
            ]
          },
          finish_reason: 'tool_calls'
        }]
      }]);
    }
    capturedToolMessages = body.messages.filter((m: { role: string }) => m.role === 'tool');
    return sseFrames([{ choices: [{ delta: { content: 'all read' }, finish_reason: 'stop' }] }]);
  });

  const events: Array<{ event: EventType; data: Record<string, unknown> }> = [];
  try {
    const driver = new EmbeddedOrchestratorDriver({ apiKey: 'fixture', maxSteps: 4 });
    const res = await driver.run({
      sessionId: 's-parallel',
      claims: makeClaims('s-parallel'),
      jwt: 'unused',
      request: baseRequest({ prompt: 'read 3 files' }),
      sandbox,
      sandboxProvider: provider,
      signal: new AbortController().signal,
      emit: (event, data) => events.push({ event, data })
    });
    assert.equal(res.text, 'all read');
    assert.ok(maxConcurrentReads >= 2, `Expected concurrent file_read calls, saw maxConcurrentReads=${maxConcurrentReads}`);
    assert.deepEqual(capturedToolMessages.map(m => m.tool_call_id), ['call_a', 'call_b', 'call_c']);
    assert.ok(capturedToolMessages[0]?.content?.includes('alpha'));
    assert.ok(capturedToolMessages[1]?.content?.includes('beta'));
    assert.ok(capturedToolMessages[2]?.content?.includes('gamma'));
    const metricsEvents = events.filter(e => e.event === 'context.metrics');
    assert.ok(metricsEvents.length >= 2, 'Should emit context.metrics on each LLM step');
    assert.equal(metricsEvents[0]!.data.contextWindow, 131072);
  } finally {
    await provider.close();
    await rm(root, { recursive: true, force: true });
  }
});

test('Phase 14: todo_write validates items and emits todo.updated SSE', async t => {
  const root = await mkdtemp(join(tmpdir(), 'p14-todo-'));
  const provider = new LocalIsolatedSandboxProvider({ root });
  const sandbox = await provider.create('u1', 's-todo');
  let step = 0;
  let invalidToolReply = '';
  t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
    const body = JSON.parse(String(init.body));
    step++;
    if (step === 1) {
      return sseFrames([{
        choices: [{
          delta: {
            tool_calls: [{
              index: 0, id: 'todo_1',
              function: {
                name: 'todo_write',
                arguments: JSON.stringify({
                  todos: [
                    { content: '拉取数据', status: 'completed' },
                    { content: '清洗并分析', status: 'in_progress' },
                    { content: '生成报告', status: 'pending' }
                  ]
                })
              }
            }]
          },
          finish_reason: 'tool_calls'
        }]
      }]);
    }
    if (step === 2) {
      // Trigger validation failure: two in_progress items
      return sseFrames([{
        choices: [{
          delta: {
            tool_calls: [{
              index: 0, id: 'todo_bad',
              function: {
                name: 'todo_write',
                arguments: JSON.stringify({
                  todos: [
                    { content: 'A', status: 'in_progress' },
                    { content: 'B', status: 'in_progress' }
                  ]
                })
              }
            }]
          },
          finish_reason: 'tool_calls'
        }]
      }]);
    }
    const lastTool = body.messages.filter((m: { role: string }) => m.role === 'tool').at(-1);
    invalidToolReply = String(lastTool?.content ?? '');
    return sseFrames([{ choices: [{ delta: { content: 'done' }, finish_reason: 'stop' }] }]);
  });

  const events: Array<{ event: EventType; data: Record<string, unknown> }> = [];
  try {
    const driver = new EmbeddedOrchestratorDriver({ apiKey: 'fixture', maxSteps: 5 });
    await driver.run({
      sessionId: 's-todo',
      claims: makeClaims('s-todo'),
      jwt: 'unused',
      request: baseRequest(),
      sandbox,
      sandboxProvider: provider,
      signal: new AbortController().signal,
      emit: (event, data) => events.push({ event, data })
    });
    const todoEvents = events.filter(e => e.event === 'todo.updated');
    assert.equal(todoEvents.length, 1);
    assert.equal((todoEvents[0]!.data.todos as unknown[]).length, 3);
    assert.match(invalidToolReply, /in_progress|仅允许|最多/);
  } finally {
    await provider.close();
    await rm(root, { recursive: true, force: true });
  }
});

for (const skipped of [false, true]) {
  test(`ask_user_question completion preserves structured ${skipped ? 'skipped' : 'answered'} confirmation and readable summary`, async t => {
    const root = await mkdtemp(join(tmpdir(), 'question-record-'));
    const provider = new LocalIsolatedSandboxProvider({ root });
    t.after(async () => { await provider.close(); await rm(root, { recursive: true, force: true }); });
    const sandbox = await provider.create('u1', 's-question-record');
    const questions = [
      { id: 'language', header: '语言', question: '使用什么语言？', options: [{ label: '中文' }, { label: '英文' }] },
      { id: 'format', question: '输出格式？' }
    ];
    const answers = skipped ? [] : [
      { id: 'format', selected: [], custom: '保留表格' },
      { id: 'language', selected: ['中文', '英文'] }
    ];
    let step = 0;
    const intro = '请先确认几个细节：';
    t.mock.method(globalThis, 'fetch', async () => ++step === 1
      ? sseFrames([{ choices: [{ delta: { content: intro, tool_calls: [{ index: 0, id: 'ask-record', function: {
        name: 'ask_user_question', arguments: JSON.stringify({ questions })
      } }] }, finish_reason: 'tool_calls' }] }])
      : sseFrames([{ choices: [{ delta: { content: '完成' }, finish_reason: 'stop' }] }]));
    const events: Array<{ event: EventType; data: Record<string, unknown> }> = [];
    const driver = new EmbeddedOrchestratorDriver({ apiKey: 'fixture', maxSteps: 3 });
    await driver.run({
      sessionId: 's-question-record', claims: makeClaims('s-question-record'), jwt: 'unused',
      request: baseRequest(), sandbox, sandboxProvider: provider, signal: new AbortController().signal,
      emit: (event, data) => events.push({ event, data }),
      askUser: async received => {
        assert.deepEqual(received, questions);
        return skipped ? { answers, skipped: true } : { answers };
      }
    });
    const started = events.find(event => event.event === 'tool.started' && event.data.toolName === 'ask_user_question')!;
    const completed = events.find(event => event.event === 'tool.completed' && event.data.toolName === 'ask_user_question')!;
    assert.equal(completed.data.spanId, started.data.spanId);
    assert.equal(completed.data.status, 'SUCCESS');
    assert.deepEqual(completed.data.questions, questions);
    assert.deepEqual(completed.data.answers, answers);
    assert.equal(completed.data.skipped, skipped);
    assert.equal(completed.data.contentOffset, `${intro}\n\n`.length);
    assert.equal(completed.data.outputSummary, skipped ? '用户跳过确认，按默认方案继续' : '已确认：输出格式？：保留表格；语言：中文、英文');
  });
}

test('Phase 14: Gateway ask_user_question + /answer + /steer + /compact HTTP round-trip', async t => {
  const root = await mkdtemp(join(tmpdir(), 'p14-http-'));
  const provider = new LocalIsolatedSandboxProvider({ root });
  const driver = new EmbeddedOrchestratorDriver({ apiKey: 'fixture', baseUrl: 'http://mock-llm.local/v1', maxSteps: 6 });
  const gw = createGateway({ jwt: JWT, sandboxProvider: provider, driver, sandboxMode: 'local' });
  await new Promise<void>(resolve => gw.server.listen(0, '127.0.0.1', resolve));
  const port = (gw.server.address() as AddressInfo).port;
  const base = `http://127.0.0.1:${port}`;
  const origFetch = globalThis.fetch;

  let llmCall = 0;
  let seenAnswerInLlm = '';
  let seenSteerInLlm = '';
  t.mock.method(globalThis, 'fetch', async (input: unknown, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : (input as Request).url;
    if (!url.startsWith('http://mock-llm.local/')) return origFetch(input as string, init);
    const body = JSON.parse(String(init?.body ?? '{}'));
    if (!body.stream) {
      return new Response(JSON.stringify({
        choices: [{ finish_reason: 'stop', message: { content: '## 会话摘要\n- 用户选择了 TypeScript 方案并补充要求输出 Markdown。' } }]
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    llmCall++;
    if (llmCall === 1) {
      return sseFrames([{
        choices: [{
          delta: {
            tool_calls: [{
              index: 0, id: 'ask_1',
              function: {
                name: 'ask_user_question',
                arguments: JSON.stringify({
                  questions: [{
                    id: 'q-lang',
                    header: '实现语言',
                    question: '您希望使用哪种语言生成脚本？',
                    options: [
                      { label: 'TypeScript', description: '强类型推荐' },
                      { label: 'Python', description: '数据分析常用' }
                    ]
                  }]
                })
              }
            }]
          },
          finish_reason: 'tool_calls'
        }]
      }]);
    }
    if (llmCall === 2) {
      const toolMsg = body.messages.find((m: { role: string; tool_call_id?: string }) => m.role === 'tool' && m.tool_call_id === 'ask_1');
      seenAnswerInLlm = String(toolMsg?.content ?? '');
      return sseFrames([{
        choices: [{
          delta: {
            tool_calls: [{ index: 0, id: 'step_2', function: { name: 'plan_step', arguments: '{"title":"应用用户偏好"}' } }]
          },
          finish_reason: 'tool_calls'
        }]
      }]);
    }
    const steerMsg = body.messages.find((m: { role: string; content?: string }) =>
      m.role === 'user' && typeof m.content === 'string' && m.content.includes('[用户运行中补充指令]'));
    seenSteerInLlm = String(steerMsg?.content ?? '');
    return sseFrames([{ choices: [{ delta: { content: '已按 TypeScript + Markdown 完成！' }, finish_reason: 'stop' }] }]);
  });

  try {
    const sid = 'sess-p14-interactive';
    const jwt = token(sid);

    // 1. Steer on idle session -> 409
    const idleSteer = await origFetch(`${base}/internal/v1/sessions/${sid}/steer`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
      body: JSON.stringify({ prompt: 'too early' })
    });
    assert.equal(idleSteer.status, 409);

    // 2. Start streaming chat and respond dynamically when user.question arrives
    const chatRes = await origFetch(`${base}/internal/v1/sessions/${sid}/chat`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
      body: JSON.stringify(baseRequest({ prompt: '帮我写个脚本' }))
    });
    assert.equal(chatRes.status, 200);

    const reader = chatRes.body!.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    let answered = false;
    let steered = false;
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      if (!answered && buffer.includes('event: user.question')) {
        const events = parseSseEvents(buffer);
        const qEv = events.find(e => e.event === 'user.question');
        if (qEv) {
          answered = true;
          const questionId = String(qEv.data.questionId);
          const steerRes = await origFetch(`${base}/internal/v1/sessions/${sid}/steer`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
            body: JSON.stringify({ prompt: '请用 Markdown 表格输出结果' })
          });
          assert.equal(steerRes.status, 202);
          steered = true;

          // Wrong questionId -> 409
          const badAns = await origFetch(`${base}/internal/v1/sessions/${sid}/answer`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
            body: JSON.stringify({ questionId: 'wrong-id', answers: [] })
          });
          assert.equal(badAns.status, 409);

          // Valid answer -> 200
          const ansRes = await origFetch(`${base}/internal/v1/sessions/${sid}/answer`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
            body: JSON.stringify({ questionId, answers: [{ id: 'q-lang', selected: ['TypeScript'] }] })
          });
          assert.equal(ansRes.status, 200);
        }
      }
    }
    const allEvents = parseSseEvents(buffer);
    assert.ok(answered, 'Should have received user.question and posted answer');
    assert.ok(steered, 'Should have posted steer during active run');
    assert.ok(allEvents.some(e => e.event === 'session.steered'), 'Should emit session.steered SSE');
    assert.ok(allEvents.some(e => e.event === 'session.completed'), 'Should complete session cleanly');
    assert.match(seenAnswerInLlm, /TypeScript/);
    assert.match(seenSteerInLlm, /Markdown 表格/);

    // 3. Manual /compact on idle session
    const compactRes = await origFetch(`${base}/internal/v1/sessions/${sid}/compact`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
      body: JSON.stringify({
        mainAgent: { model: 'deepseek-chat', contextWindow: 4096 },
        history: [
          { messageId: '101', role: 'user', content: 'A'.repeat(2000) },
          { messageId: '102', role: 'assistant', content: 'B'.repeat(2000) },
          { messageId: '103', role: 'user', content: 'C'.repeat(2000) },
          { messageId: '104', role: 'assistant', content: 'D'.repeat(2000) },
          { messageId: '105', role: 'user', content: '最新问题' },
          { messageId: '106', role: 'assistant', content: '最新回答' }
        ]
      })
    });
    assert.equal(compactRes.status, 200);
    const compactData = await compactRes.json() as Record<string, unknown>;
    assert.equal(compactData.compacted, true);
    assert.equal(compactData.compactedUntilMessageId, '104');
    assert.match(String(compactData.summary), /TypeScript/);
    assert.ok(Number(compactData.compactedTokens) < Number(compactData.originalTokens));
  } finally {
    await gw.close();
    await rm(root, { recursive: true, force: true });
  }
});

test('Phase 14: Multimodal vision embeds valid PNG as image_url and ContextManager offloads old images', async t => {
  const root = await mkdtemp(join(tmpdir(), 'p14-vision-'));
  const provider = new LocalIsolatedSandboxProvider({ root });
  const sandbox = await provider.create('u1', 's-vision');
  await sandbox.writeFile('/workspace/uploads/red.png', TINY_PNG);
  await sandbox.writeFile('/workspace/uploads/fake.png', 'not-a-real-png');

  let capturedUserContent: unknown;
  t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
    const body = JSON.parse(String(init.body));
    capturedUserContent = body.messages.at(-1)?.content;
    return sseFrames([{ choices: [{ delta: { content: '这是一张红色图片。' }, finish_reason: 'stop' }] }]);
  });

  try {
    const driver = new EmbeddedOrchestratorDriver({ apiKey: 'fixture', maxSteps: 2 });
    const result = await driver.run({
      sessionId: 's-vision',
      claims: makeClaims('s-vision'),
      jwt: 'unused',
      request: baseRequest({
        prompt: '描述这张图',
        inputFiles: [
          { fileId: '1', fileName: 'red.png', downloadUrl: 'http://unused/1', targetPath: '/workspace/uploads/red.png' },
          { fileId: '2', fileName: 'fake.png', downloadUrl: 'http://unused/2', targetPath: '/workspace/uploads/fake.png' }
        ]
      }),
      sandbox,
      sandboxProvider: provider,
      signal: new AbortController().signal,
      emit: () => {}
    });
    assert.equal(result.text, '这是一张红色图片。');
    assert.ok(Array.isArray(capturedUserContent), 'User content should be multimodal array when valid PNG is attached');
    const parts = capturedUserContent as Array<{ type: string; image_url?: { url: string }; text?: string }>;
    assert.equal(parts.filter(p => p.type === 'image_url').length, 1, 'Only magic-byte valid PNG should be embedded');
    assert.match(parts.find(p => p.type === 'image_url')!.image_url!.url, /^data:image\/png;base64,/);

    // Test ContextManager token estimation & image offloading
    const multimodalMessages: ContextMessage[] = [
      { role: 'system', content: 'sys' },
      { role: 'user', content: [{ type: 'text', text: 'turn 1' }, { type: 'image_url', image_url: { url: 'data:image/png;base64,AAA' } }] },
      { role: 'assistant', content: 'reply 1' },
      { role: 'user', content: [{ type: 'text', text: 'turn 2' }, { type: 'image_url', image_url: { url: 'data:image/png;base64,BBB' } }] },
      { role: 'assistant', content: 'reply 2' }
    ];
    assert.ok(estimateContentTokens(multimodalMessages[1]!.content) >= 1000);
    const metrics = computeContextMetrics(multimodalMessages, [{ type: 'function', function: { name: 'a' } }], 131072);
    assert.ok(metrics.usedTokens >= 2000);
    assert.ok(metrics.systemTokens > 0 && metrics.toolsTokens > 0 && metrics.messageTokens >= 2000);

    const offloadedCount = offloadImagesInMessages(multimodalMessages, 2);
    assert.equal(offloadedCount, 1, 'Should offload older image while preserving recent tail');
    assert.match(String(multimodalMessages[1]!.content), new RegExp(IMAGE_OFFLOAD_PLACEHOLDER.replace(/[[\]()]/g, '\\$&')));
    assert.equal((multimodalMessages[3]!.content as Array<{ type: string }>)[1]!.type, 'image_url');
  } finally {
    await provider.close();
    await rm(root, { recursive: true, force: true });
  }
});
