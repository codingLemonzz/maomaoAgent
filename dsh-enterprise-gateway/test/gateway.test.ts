import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { rm, stat, symlink, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { createGateway } from '../src/server.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { DockerSandboxProvider } from '../src/sandbox/DockerSandboxProvider.js';
import { sseMessages } from '../src/transport.js';
import { httpFixture, issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';
import type { HarnessRuntimeDriver } from '../src/harness/HarnessRuntimeDriver.js';
import type { HistoryMessage } from '../src/types.js';
import { buildCompactionCheckpointMessage, COMPACTION_INSTRUCTION, estimateMessagesTokens, foldOversizedMessage, PRUNE_MARKER,
  resolveCompactionPolicy, selectCompactablePrefix, type ContextMessage } from '../src/context/ContextManager.js';

// Reused HTTP/session lifecycle for context tests; all upstream requests still use real fetch/SSE.
async function contextGateway(driver: HarnessRuntimeDriver) {
  const temp = await temporaryDirectory();
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver, sandboxMode: 'local' });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  return { url: `http://127.0.0.1:${address.port}/internal/v1/sessions/context/chat`,
    headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('context') },
    async close() { await gateway.close(); await temp.cleanup(); } };
}
interface ContextPayload { model: string; messages: ContextMessage[]; stream: boolean; tools?: unknown[]; max_tokens?: number }

test('Context history: exact system/checkpoint/history/toolSummary/current order and CONFIG isolation', async () => {
  const requests: ContextPayload[] = [];
  const remote = await httpFixture((req, res) => {
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      requests.push(JSON.parse(body) as ContextPayload);
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      const delta = requests.length === 1 ? { tool_calls: [{ index: 0, id: 'delegate', type: 'function', function: { name: 'subagent_delegate', arguments: JSON.stringify({ agentCode: 'child', prompt: '仅处理委派任务' }) } }] } : { content: '完成' };
      res.end(`data: ${JSON.stringify({ choices: [{ delta, finish_reason: requests.length === 1 ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
    });
  });
  const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret' }));
  const history: HistoryMessage[] = [{ messageId: '2133809253834670081', role: 'user', content: '先前需求', toolSummary: '用户条目的工具记录不注入' },
    { messageId: '2133809253834670082', role: 'assistant', content: '已确认 42', toolSummary: 'https://example.com/report；MCP erp.query；scripts/analyze.py；outputs/report.csv' }];
  try {
    const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '继续分析', compactedSummary: '之前已核对数据', history,
      mainAgent: { systemPrompt: '主脑系统指令' }, authorizedSubagents: [{ agentCode: 'child', type: 'CONFIG', shareSandbox: true, systemPrompt: '子 Agent 独立指令' }] }) });
    const events = []; for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
    assert.equal(events.at(-1)?.event, 'session.completed'); assert.equal(requests.length, 3);
    const main = requests[0]!.messages;
    assert.match(String(main[0]!.content ?? ''), /^主脑系统指令/);
    // Keep systemPrompt prefix stable across turns: history toolSummary moves to current user turn instead of mutating messages[0].
    assert.ok(!String(main[0]!.content ?? '').includes(history[1]!.toolSummary!));
    assert.ok(!String(main[0]!.content ?? '').includes(history[0]!.toolSummary!));
    assert.deepEqual(main.slice(1, 4), [buildCompactionCheckpointMessage('之前已核对数据'), { role: 'user', content: '先前需求' },
      { role: 'assistant', content: '已确认 42' }]);
    assert.equal(main[4]!.role, 'user');
    assert.ok(String(main[4]!.content ?? '').includes(history[1]!.toolSummary!));
    assert.ok(!String(main[4]!.content ?? '').includes(history[0]!.toolSummary!));
    assert.ok(String(main[4]!.content ?? '').endsWith('继续分析\n附件：[]'));
    const child = requests[1]!.messages;
    assert.equal(child.length, 2); assert.match(String(child[0]!.content ?? ''), /^子 Agent 独立指令/);
    assert.deepEqual(child[1], { role: 'user', content: '仅处理委派任务\n附件：[]' });
    assert.doesNotMatch(JSON.stringify(child), /之前已核对数据|先前需求|example.com|report.csv/);
    const injected = events.filter(event => event.event === 'context.injected');
    assert.equal(injected[0]?.data.historyCount, 2); assert.equal(injected[0]?.data.hasCompactedSummary, true); assert.match(String(injected[0]?.data.summary), /2 条历史消息/);
    assert.equal(injected[1]?.data.historyCount, 0); assert.equal(injected[1]?.data.hasCompactedSummary, false);
    assert.deepEqual(requests[2]!.messages.slice(0, 5), main);
    assert.equal(events.some(event => event.event === 'context.compacted'), false);
  } finally { await gateway.close(); await remote.close(); }
});

test('Context compaction: automatic 80% trigger, exact KV prefix, 16% retention and rolling checkpoint IDs', async () => {
  const history: HistoryMessage[] = Array.from({ length: 10 }, (_, index) => ({ messageId: '21338092538346700' + String(index + 1).padStart(2, '0'), role: index % 2 ? 'assistant' : 'user', content: `历史${index + 1}：` + '中'.repeat(600) }));
  const summaries: ContextPayload[] = [];
  const turns: ContextPayload[] = [];
  const remote = await httpFixture((req, res) => {
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const payload = JSON.parse(body) as ContextPayload;
      if (!payload.stream) {
        summaries.push(payload);
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ choices: [{ message: { content: `检查点${summaries.length}：已确认数据 42，来源 https://example.com/data` }, finish_reason: 'stop' }] }));
      } else {
        turns.push(payload);
        res.writeHead(200, { 'Content-Type': 'text/event-stream' });
        const delta = turns.length === 1 ? { tool_calls: [{ index: 0, id: 'progress', type: 'function', function: { name: 'plan_step', arguments: JSON.stringify({ title: '核对阶段' + '新'.repeat(900) }) } }] } : { content: '继续任务完成' };
        res.end(`data: ${JSON.stringify({ choices: [{ delta, finish_reason: turns.length === 1 ? 'tool_calls' : 'stop' }], usage: { prompt_tokens: turns.length === 1 ? 4000 : 100, completion_tokens: 1 } })}\n\ndata: [DONE]\n\n`);
      }
    });
  });
  const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret' }));
  try {
    const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '当前任务', history, mainAgent: { contextWindow: 4096 } }) });
    const events = []; for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
    assert.equal(events.at(-1)?.event, 'session.completed', JSON.stringify(events));
    assert.equal(summaries.length, 2); assert.equal(turns.length, 2);
    const policy = resolveCompactionPolicy(4096);
    const initial: ContextMessage[] = [turns[0]!.messages[0]!, ...history.map(({ role, content }) => ({ role, content })), { role: 'user', content: '当前任务\n附件：[]' }];
    const region = selectCompactablePrefix(initial, policy.retainTokens)!;
    assert.equal(region.endIdx, 8);
    assert.ok(estimateMessagesTokens(initial, turns[0]!.tools) >= policy.thresholdTokens);
    assert.deepEqual(summaries[0]!.messages, [...initial.slice(0, region.endIdx + 1), { role: 'user', content: COMPACTION_INSTRUCTION }]);
    assert.deepEqual(turns[0]!.messages.slice(2), initial.slice(region.endIdx + 1));
    assert.ok(estimateMessagesTokens(turns[0]!.messages.slice(2)) >= policy.retainTokens);
    for (const request of summaries) {
      assert.equal(request.tools, undefined); assert.equal(request.max_tokens, Math.max(4096, Math.min(8192, policy.outputReserve)));
      assert.deepEqual(request.messages[0], initial[0]); assert.deepEqual(request.messages.at(-1), { role: 'user', content: COMPACTION_INSTRUCTION });
    }
    assert.deepEqual(summaries[1]!.messages.slice(0, -1), turns[0]!.messages.slice(0, -1));
    assert.match(String(summaries[1]!.messages[1]!.content ?? ''), /<compacted-summary>\n检查点1/);
    assert.deepEqual(turns[1]!.messages.slice(2, 3), [{ role: 'user', content: '当前任务\n附件：[]' }]);
    assert.equal(turns[1]!.messages[3]!.tool_calls?.[0]?.id, 'progress'); assert.equal(turns[1]!.messages[4]!.tool_call_id, 'progress');
    const compacted = events.filter(event => event.event === 'context.compacted');
    assert.equal(compacted.length, 2);
    assert.deepEqual(compacted.map(event => event.data.compactedUntilMessageId), [history[7]!.messageId, history[9]!.messageId]);
    assert.deepEqual(compacted.map(event => event.data.compactedMessages), [8, 3]);
    assert.deepEqual(compacted.map(event => event.data.retainedMessages), [3, 3]);
    for (const [index, event] of compacted.entries()) {
      assert.equal(event.data.reason, 'threshold'); assert.ok(Number(event.data.originalTokens) > Number(event.data.compactedTokens));
      assert.equal(event.data.originalTokens, estimateMessagesTokens(summaries[index]!.messages.slice(1, -1)));
      assert.equal(event.data.compactedTokens, estimateMessagesTokens([turns[index]!.messages[1]!]));
      assert.equal(event.data.summary, `检查点${index + 1}：已确认数据 42，来源 https://example.com/data`);
    }
    assert.equal(events.some(event => event.event === 'session.error'), false);
  } finally { await gateway.close(); await remote.close(); }
});

test('Context summarization: shrink guard and deterministic fallback keep the turn usable and credentials private', async t => {
  for (const failure of ['non-shrinking', 'http-failure', 'invalid-json', 'credentials', 'tool-call', 'empty', 'incomplete'] as const) await t.test(failure, async () => {
    const history: HistoryMessage[] = Array.from({ length: 8 }, (_, index) => ({ messageId: String(index + 1), role: index % 2 ? 'assistant' : 'user', content: '历史'.repeat(400) }));
    let summaryCalls = 0;
    let finalRequest: ContextPayload | undefined;
    const remote = await httpFixture((req, res) => {
      const chunks: Buffer[] = []; req.on('data', chunk => { chunks.push(Buffer.from(chunk as Uint8Array)); }); req.on('end', () => {
        const payload = JSON.parse(Buffer.concat(chunks).toString('utf8')) as ContextPayload;
        if (payload.stream) {
          finalRequest = payload; res.writeHead(200, { 'Content-Type': 'text/event-stream' }).end('data: {"choices":[{"delta":{"content":"任务完成"},"finish_reason":"stop"}]}\n\n'); return;
        }
        summaryCalls++;
        if (failure === 'http-failure') { res.writeHead(503).end('context-test-secret'); return; }
        if (failure === 'invalid-json') { res.writeHead(200).end('invalid context-test-secret'); return; }
        const content = failure === 'non-shrinking' ? '增'.repeat(10000) : failure === 'credentials' ? 'context-test-secret' : failure === 'empty' ? '' : '小摘要';
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ choices: [{ message: { content,
          ...(failure === 'tool-call' ? { tool_calls: [{ id: 'unsafe', function: { name: 'script_exec', arguments: '{}' } }] } : {}) }, finish_reason: failure === 'incomplete' ? 'length' : 'stop' }] }));
      });
    });
    const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret' }));
    try {
      const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '当前任务', history, mainAgent: { contextWindow: 4096 } }) });
      const events = []; for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
      assert.equal(events.at(-1)?.event, 'session.completed'); assert.equal(summaryCalls, 1);
      assert.doesNotMatch(JSON.stringify(events), /context-test-secret/);
      if (failure === 'non-shrinking') {
        assert.deepEqual(finalRequest!.messages.slice(1, -1), history.map(({ role, content }) => ({ role, content })));
        assert.equal(events.some(event => event.event === 'context.compacted'), false);
      } else {
        const compacted = events.find(event => event.event === 'context.compacted')!.data;
        assert.ok(Number(compacted.compactedTokens) < Number(compacted.originalTokens)); assert.match(String(compacted.summary), /确定性裁剪/);
        assert.ok(events.some(event => event.event === 'plan.step' && String(event.data.title).includes('自动摘要失败')));
      }
      assert.deepEqual(finalRequest!.messages.at(-1), { role: 'user', content: '当前任务\n附件：[]' });
      assert.equal(events.some(event => event.event === 'script.started'), false);
    } finally { await gateway.close(); await remote.close(); }
  });
});

test('Context overflow: emergency compaction recovers HTTP/SSE errors and retries at most once', async t => {
  for (const failure of ['http-400', 'http-413', 'http-422', 'sse-error', 'sse-event', 'repeated', 'non-overflow'] as const) await t.test(failure, async () => {
    const history: HistoryMessage[] = Array.from({ length: 8 }, (_, index) => ({ messageId: '21338092538346700' + String(index + 1).padStart(2, '0'), role: index % 2 ? 'assistant' : 'user', content: '中'.repeat(400) }));
    const turns: ContextPayload[] = []; const summaries: ContextPayload[] = [];
    const remote = await httpFixture((req, res) => {
      const chunks: Buffer[] = []; req.on('data', chunk => { chunks.push(Buffer.from(chunk as Uint8Array)); }); req.on('end', () => {
        const payload = JSON.parse(Buffer.concat(chunks).toString('utf8')) as ContextPayload;
        if (!payload.stream) {
          summaries.push(payload); res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ choices: [{ message: { content: '应急检查点：来源 https://example.com/data，继续当前任务。' }, finish_reason: 'stop' }] })); return;
        }
        turns.push(payload);
        if (turns.length === 1 || failure === 'repeated') {
          if (failure === 'sse-error') res.writeHead(200, { 'Content-Type': 'text/event-stream' }).end('data: {"error":{"message":"maximum context length exceeded context-test-secret"}}\n\n');
          else if (failure === 'sse-event') res.writeHead(200, { 'Content-Type': 'text/event-stream' }).end('event: error\ndata: prompt is too long context-test-secret\n\n');
          else res.writeHead(failure === 'non-overflow' ? 503 : failure === 'http-413' ? 413 : failure === 'http-422' ? 422 : 400).end(JSON.stringify({ error: { message: failure === 'non-overflow' ? 'unavailable context-test-secret' : 'maximum context length exceeded context-test-secret' } }));
        } else res.writeHead(200, { 'Content-Type': 'text/event-stream' }).end('data: {"choices":[{"delta":{"content":"已恢复完成"},"finish_reason":"stop"}]}\n\n');
      });
    });
    const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret', maxSteps: 1 }));
    try {
      const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '当前任务', history, mainAgent: { contextWindow: 8192 } }) });
      const events = []; for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
      assert.doesNotMatch(JSON.stringify(events), /context-test-secret/);
      assert.ok(estimateMessagesTokens(turns[0]!.messages, turns[0]!.tools) < resolveCompactionPolicy(8192).thresholdTokens, 'no pre-turn threshold compaction');
      if (failure === 'non-overflow') { assert.equal(turns.length, 1); assert.equal(summaries.length, 0); assert.equal(events.at(-1)?.event, 'session.error'); return; }
      assert.equal(turns.length, 2); assert.equal(summaries.length, 1);
      const region = selectCompactablePrefix(turns[0]!.messages, Math.floor(resolveCompactionPolicy(8192).retainTokens * 0.5))!;
      assert.deepEqual(summaries[0]!.messages, [...turns[0]!.messages.slice(0, region.endIdx + 1), { role: 'user', content: COMPACTION_INSTRUCTION }]);
      assert.deepEqual(turns[1]!.messages.slice(2), turns[0]!.messages.slice(region.endIdx + 1));
      const compacted = events.filter(event => event.event === 'context.compacted'); assert.equal(compacted.length, 1);
      assert.equal(compacted[0]?.data.reason, 'overflow'); assert.equal(compacted[0]?.data.compactedUntilMessageId, history[region.endIdx - 1]!.messageId);
      assert.ok(Number(compacted[0]?.data.compactedTokens) < Number(compacted[0]?.data.originalTokens));
      assert.equal(events.at(-1)?.event, failure === 'repeated' ? 'session.error' : 'session.completed');
      assert.equal(events.filter(event => event.event === 'session.error').length, failure === 'repeated' ? 1 : 0);
      if (failure !== 'repeated') assert.equal(events.at(-1)?.data.content, '已恢复完成');
    } finally { await gateway.close(); await remote.close(); }
  });
});

test('Context input: 6 MiB default accepts rich history and rejects oversized HTTP bodies', async () => {
  let calls = 0;
  const driver: HarnessRuntimeDriver = { mode: 'test', async run(context) {
    calls++; assert.equal(context.request.history?.length, 6); assert.equal(context.request.history?.[0]?.content.length, 400000);
    return { text: '接受大历史', promptTokens: 0, completionTokens: 0 };
  } };
  const gateway = await contextGateway(driver);
  try {
    const history = Array.from({ length: 6 }, () => ({ role: 'user', content: 'x'.repeat(400000) }));
    const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '当前', history }) });
    assert.equal(response.status, 200);
    const events = []; for await (const message of sseMessages(response)) events.push(message);
    assert.equal(events.at(-1)?.event, 'session.completed'); assert.equal(calls, 1);
    const tooLarge = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '当前', history: Array.from({ length: 7 }, () => ({ role: 'user', content: '中'.repeat(400000) })) }) });
    assert.equal(tooLarge.status, 413); await tooLarge.text(); assert.equal(calls, 1);
  } finally { await gateway.close(); }
});

test('Context overflow: a single huge active message folds for retry; unchanged short input fails cleanly', async t => {
  for (const huge of [false, true]) await t.test(huge ? 'oversized-active-message' : 'no-compactable-region', async () => {
    const turns: ContextPayload[] = [];
    const remote = await httpFixture((req, res) => {
      const chunks: Buffer[] = []; req.on('data', chunk => { chunks.push(Buffer.from(chunk as Uint8Array)); }); req.on('end', () => {
        const payload = JSON.parse(Buffer.concat(chunks).toString('utf8')) as ContextPayload; assert.equal(payload.stream, true, 'no eligible summary prefix'); turns.push(payload);
        if (turns.length === 1) res.writeHead(400).end('maximum context length exceeded');
        else res.writeHead(200, { 'Content-Type': 'text/event-stream' }).end('data: {"choices":[{"delta":{"content":"完成"},"finish_reason":"stop"}]}\n\n');
      });
    });
    const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret', maxSteps: 1 }));
    try {
      const prompt = huge ? '中'.repeat(20000) : '当前任务';
      const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt, mainAgent: { contextWindow: 8192 } }) });
      const events = []; for await (const message of sseMessages(response)) events.push(message);
      assert.equal(turns.length, huge ? 2 : 1); assert.equal(events.at(-1)?.event, huge ? 'session.completed' : 'session.error');
      if (huge) {
        assert.deepEqual(turns[1]!.messages[0], turns[0]!.messages[0]);
        assert.equal(turns[1]!.messages[1]!.content, foldOversizedMessage(prompt + '\n附件：[]', Math.floor(resolveCompactionPolicy(8192).thresholdTokens * 0.45 * 2.5)));
      }
    } finally { await gateway.close(); await remote.close(); }
  });
});

test('Context pruning: mid-turn prunes older tools without a summary and overflow prunes the protected active result', async () => {
  const turns: ContextPayload[] = [];
  const remote = await httpFixture((req, res) => {
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const payload = JSON.parse(body) as ContextPayload; assert.equal(payload.stream, true, 'pruning alone is sufficient'); turns.push(payload);
      if (turns.length === 2) { res.writeHead(413).end('too many tokens'); return; }
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      const delta = turns.length === 1 ? { tool_calls: [0, 1, 2].map(index => ({ index, id: 'read-' + index, type: 'function', function: { name: 'file_read', arguments: '{"path":"uploads/large.txt"}' } })) } : { content: '输出已核对' };
      res.end(`data: ${JSON.stringify({ choices: [{ delta, finish_reason: turns.length === 1 ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
    });
  });
  const driver = new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret' });
  const gateway = await contextGateway({ mode: 'embedded', async run(context) {
    await context.sandbox.writeFile('uploads/large.txt', 'x'.repeat(10000));
    return driver.run(context);
  } });
  try {
    const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '读取文件', mainAgent: { contextWindow: 65536 } }) });
    const events = []; for await (const message of sseMessages(response)) events.push(message);
    assert.equal(events.at(-1)?.event, 'session.completed'); assert.equal(turns.length, 3);
    const firstTool = JSON.stringify('x'.repeat(10000));
    const regularPrune = firstTool.slice(0, 4096) + PRUNE_MARKER + firstTool.slice(-1024);
    const midTurnTools = turns[1]!.messages.filter(message => message.role === 'tool');
    assert.deepEqual(midTurnTools.map(message => message.content), [regularPrune, firstTool, firstTool]);
    const overflowTools = turns[2]!.messages.filter(message => message.role === 'tool');
    assert.deepEqual(overflowTools.map(message => message.content), [regularPrune, firstTool, firstTool].map(text => text.slice(0, 1024) + PRUNE_MARKER + text.slice(-512)));
    assert.equal(events.some(message => message.event === 'session.error'), false);
    assert.deepEqual(turns[2]!.messages[2]!.tool_calls?.map(call => call.id), ['read-0', 'read-1', 'read-2']);
    assert.deepEqual(overflowTools.map(message => message.tool_call_id), ['read-0', 'read-1', 'read-2']);
  } finally { await gateway.close(); await remote.close(); }
});

test('Context input: oversized historical messages fold safely and blank checkpoints stay absent', async () => {
  let payload: ContextPayload | undefined;
  const remote = await httpFixture((req, res) => {
    const chunks: Buffer[] = []; req.on('data', chunk => { chunks.push(Buffer.from(chunk as Uint8Array)); }); req.on('end', () => {
      payload = JSON.parse(Buffer.concat(chunks).toString('utf8')) as ContextPayload;
      res.writeHead(200, { 'Content-Type': 'text/event-stream' }).end('data: {"choices":[{"delta":{"content":"完成"},"finish_reason":"stop"}]}\n\n');
    });
  });
  const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ baseUrl: remote.url, apiKey: 'context-test-secret' }));
  try {
    const content = '😀'.repeat(10000);
    const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '继续', compactedSummary: ' \n\t', history: [{ role: 'user', content }], mainAgent: { contextWindow: 8192 } }) });
    const events = []; for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
    assert.equal(events.at(-1)?.event, 'session.completed'); assert.equal(payload?.messages.length, 3);
    const limit = Math.floor(resolveCompactionPolicy(8192).thresholdTokens * 0.45 * 2.5);
    assert.equal(payload!.messages[1]!.content, foldOversizedMessage(content, limit));
    assert.doesNotMatch(payload!.messages[1]!.content!, /[\uD800-\uDFFF]/u); assert.ok(payload!.messages[1]!.content!.includes(PRUNE_MARKER));
    assert.equal(events.find(event => event.event === 'context.injected')?.data.hasCompactedSummary, false);
  } finally { await gateway.close(); await remote.close(); }
});

test('Mock context: large history compacts deterministically without a model endpoint', async () => {
  const gateway = await contextGateway(new EmbeddedOrchestratorDriver({ mode: 'mock' }));
  try {
    const response = await fetch(gateway.url, { method: 'POST', headers: gateway.headers, body: JSON.stringify({ prompt: '当前任务', executionMode: 'READ_ONLY',
      history: Array.from({ length: 10 }, (_, index) => ({ role: index % 2 ? 'assistant' : 'user', content: '历史'.repeat(400), messageId: String(index + 1) })), mainAgent: { contextWindow: 4096 } }) });
    const events = []; for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
    assert.equal(events.at(-1)?.event, 'session.completed');
    const compacted = events.find(event => event.event === 'context.compacted')!.data;
    assert.equal(compacted.reason, 'threshold'); assert.match(String(compacted.summary), /确定性裁剪/); assert.ok(Number(compacted.compactedTokens) < Number(compacted.originalTokens));
  } finally { await gateway.close(); }
});

test('HTTP SSE: main agent overrides the model endpoint, key and context window without exposing credentials', async () => {
  const temp = await temporaryDirectory();
  const requests: { url?: string; authorization?: string; body: string }[] = [];
  const remote = await httpFixture((req, res) => {
    let body = '';
    req.on('data', chunk => { body += String(chunk); });
    req.on('end', () => {
      requests.push({ url: req.url, authorization: req.headers.authorization, body });
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      if (req.url === '/bad/chat/completions') res.end('data: request-secret\n\n');
      else if (req.url === '/echo/chat/completions') res.end('data: {"choices":[{"delta":{"content":"request-"}}]}\n\ndata: {"choices":[{"delta":{"content":"secret"},"finish_reason":"stop"}]}\n\n');
      else res.end('data: {"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}\n\n');
    });
  });
  const driver = new EmbeddedOrchestratorDriver({ baseUrl: remote.url + '/default', apiKey: 'default-secret' });
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver, sandboxMode: 'local' });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  const url = `http://127.0.0.1:${address.port}/internal/v1/sessions/override/chat`;
  const headers = { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('override') };
  try {
    for (const [path, apiKey] of [['custom', ' request-secret '], ['bad', 'request-secret'], ['echo', 'request-secret'], ['invalid', 'request-secret\ninvalid']] as const) {
      const mainAgent = { model: 'custom-model', baseUrl: ` ${remote.url}/${path}/ `, apiKey, contextWindow: 8192 };
      const response = await fetch(url, { method: 'POST', headers, body: JSON.stringify({ prompt: 'test', mainAgent }) });
      assert.equal(response.status, 200);
      const events = []; for await (const event of sseMessages(response)) events.push(event);
      assert.doesNotMatch(JSON.stringify(events), /request-secret|default-secret/);
      if (path === 'custom') {
        assert.equal(events.at(-1)?.event, 'session.completed');
        assert.equal(JSON.parse(events.at(-1)!.data).contextWindow, 8192);
        assert.equal(requests[0]?.url, '/custom/chat/completions');
        assert.equal(requests[0]?.authorization, 'Bearer request-secret');
        assert.equal(JSON.parse(requests[0]!.body).model, 'custom-model');
        assert.doesNotMatch(requests[0]!.body, /request-secret|default-secret/);
      } else assert.equal(events.at(-1)?.event, 'session.error');
    }
    assert.equal(requests.length, 3);
  } finally { await gateway.close(); await remote.close(); await temp.cleanup(); }
});

async function readMultipartOutput(req: import('node:http').IncomingMessage): Promise<{ fileName: string; content: Buffer; sha256: string; sandboxPath: string; size: number }> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) chunks.push(Buffer.from(chunk as Uint8Array));
  const form = await new Response(Buffer.concat(chunks), {
    headers: { 'content-type': String(req.headers['content-type'] ?? '') }
  }).formData();
  const blob = form.get('file') as File | Blob | null;
  const content = blob ? Buffer.from(await blob.arrayBuffer()) : Buffer.alloc(0);
  return {
    fileName: String(form.get('fileName') ?? ''),
    sandboxPath: String(form.get('sandboxPath') ?? ''),
    sha256: String(form.get('sha256') ?? ''),
    size: Number(form.get('size') ?? content.length),
    content
  };
}

test('HTTP SSE E2E: authenticated upload, real script, skill, CONFIG + EXTERNAL A2A JWT, artifact callback, completed', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const jwt = token('e2e'); let receivedJwt: string | undefined; let callbackJwt: string | undefined; let downloadJwt: string | undefined;
  const uploaded: { fileName: string; content: Buffer }[] = [];
  const upstream = await httpFixture((req, res) => {
    if (req.url === '/multiAgent/internal/file/download/file-1') {
      downloadJwt = req.headers['x-internal-user-token'] as string;
      if (downloadJwt !== jwt) { res.writeHead(401).end(); return; }
      res.end('name,amount\nAlice,10\nBob,20\n'); return;
    }
    if (req.url === '/a2a') {
      receivedJwt = req.headers['x-internal-user-token'] as string;
      let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
        const rpc = JSON.parse(body) as { id: string; method: string; params: { message: { parts: { text: string }[] } } };
        assert.equal(rpc.method, 'message/stream'); assert.match(rpc.params.message.parts[0]!.text, /分析/);
        res.writeHead(200, { 'Content-Type': 'text/event-stream' });
        res.end(`data: ${JSON.stringify({ jsonrpc: '2.0', id: rpc.id, result: { kind: 'task', id: 'remote-task', status: { state: 'completed' }, artifacts: [{ parts: [{ kind: 'text', text: 'finance verified' }] }] } })}\n\n`);
      }); return;
    }
    if (req.url === '/callback') {
      callbackJwt = req.headers['x-internal-user-token'] as string;
      void readMultipartOutput(req).then(file => {
        uploaded.push(file);
        res.setHeader('Content-Type', 'application/json');
        res.end(JSON.stringify({ fileId: 'oss-' + uploaded.length }));
      });
      return;
    }
    res.writeHead(404).end();
  });
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: provider, driver: new EmbeddedOrchestratorDriver({ mode: 'mock' }), sandboxMode: 'local' });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string'); const base = `http://127.0.0.1:${address.port}`;
  try {
    assert.deepEqual(await fetch(base + '/health').then(r => r.json()), { status: 'ok', runtimeMode: 'mock', sandboxMode: 'local' });
    const response = await fetch(base + '/internal/v1/sessions/e2e/chat', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt }, body: JSON.stringify({
      prompt: '分析上传文件并生成报告', inputFiles: [{ fileName: 'sales.csv', downloadUrl: upstream.url + '/multiAgent/internal/file/download/file-1' }], mainAgent: { systemPrompt: '分析主脑' },
      authorizedSkills: [{ skillKey: 'sales-analysis', description: '分析销售表格', whenToUse: '有销售附件时', skillMd: '# Sales\nAnalyze uploaded CSV files.' }],
      authorizedMcpServers: [], authorizedSubagents: [
        { agentCode: 'writer', type: 'CONFIG', systemPrompt: '整理报告', shareSandbox: true, skillKeys: ['sales-analysis'], allowedTools: ['skill_load', 'file_read', 'file_list'] },
        { agentCode: 'finance', type: 'EXTERNAL', protocol: 'A2A', endpoint: upstream.url + '/a2a', passUserJwt: true }
      ], outputUploadCallback: upstream.url + '/callback'
    }) });
    assert.equal(response.status, 200);
    const events: { event: string; data: Record<string, unknown> }[] = [];
    for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
    for (const event of ['session.started', 'context.injected', 'model.step.started', 'model.step.completed', 'tool.started', 'tool.completed', 'plan.step', 'skill.loaded', 'script.started', 'script.output', 'subagent.started', 'subagent.finished', 'file.output', 'assistant.delta', 'session.completed']) assert.ok(events.some(item => item.event === event), event);
    assert.equal(events.some(event => event.event === 'session.error'), false, JSON.stringify(events));
    assert.equal(events.at(-1)?.event, 'session.completed'); assert.equal(receivedJwt, jwt); assert.equal(callbackJwt, jwt);
    assert.equal(downloadJwt, jwt);
    const completed = events.at(-1)!.data;
    for (const field of ['steps', 'llmMs', 'toolMs', 'ttftMs', 'decodeMs', 'cacheReadTokens', 'contextWindow', 'promptTokens', 'completionTokens']) assert.equal(typeof completed[field], 'number', field);
    assert.equal(completed.steps, 2); assert.equal(completed.contextWindow, 131072); assert.equal(completed.status, 'SUCCESS'); assert.equal(typeof completed.content, 'string');
    const rootSteps = events.filter(event => event.event === 'model.step.completed' && !event.data.agentCode);
    for (const [metric, field] of [['llmMs', 'durationMs'], ['ttftMs', 'ttftMs'], ['decodeMs', 'decodeMs'], ['cacheReadTokens', 'cacheReadTokens']] as const) {
      assert.equal(completed[metric], rootSteps.reduce((sum, event) => sum + Number(event.data[field]), 0));
    }
    assert.equal(completed.toolMs, events.filter(event => event.event === 'tool.completed' && !event.data.agentCode).reduce((sum, event) => sum + Number(event.data.durationMs), 0));
    const context = events.find(event => event.event === 'context.injected' && !event.data.agentCode)!.data;
    assert.equal(context.skillCount, 1); assert.equal(context.mcpCount, 0); assert.equal(context.subagentCount, 2);
    assert.deepEqual(context.inputFiles, ['/workspace/uploads/sales.csv']); assert.equal(context.executionMode, 'WORKSPACE_WRITE');
    assert.equal(events.filter(item => item.event === 'subagent.finished' && item.data.status === 'SUCCESS').length, 2);
    const report = uploaded.find(file => file.fileName === 'analysis.json'); assert.ok(report);
    assert.equal((JSON.parse(report.content.toString('utf8')) as { inputs: { name: string; lines: number }[] }).inputs[0]?.lines, 3);
    assert.ok(events.filter(item => item.event === 'file.output').every(item => String(item.data.fileId).startsWith('oss-')));
    const denied = await fetch(base + '/internal/v1/sessions/e2e', { method: 'DELETE', headers: { 'X-Internal-User-Token': token('e2e', { userId: '102' }) } }); assert.equal(denied.status, 403);
    const deleted = await fetch(base + '/internal/v1/sessions/e2e', { method: 'DELETE', headers: { 'X-Internal-User-Token': jwt } }); assert.equal(deleted.status, 204);
    await assert.rejects(stat(join(temp.root, '101/e2e/workspace')), /ENOENT/);
  } finally { await gateway.close(); await upstream.close(); await temp.cleanup(); }
});

test('HTTP: JWT failure, wrong session, malformed payload, run conflict and cancellation are enforced', async () => {
  const temp = await temporaryDirectory();
  const driver: HarnessRuntimeDriver = { mode: 'test', async run(context) {
    await context.sandbox.exec([process.execPath, '-e', 'setInterval(()=>{},1000)'], { signal: context.signal });
    return { text: '', promptTokens: 0, completionTokens: 0 };
  } };
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver, sandboxMode: 'local' });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening'); const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  const url = `http://127.0.0.1:${address.port}/internal/v1/sessions/cancel`;
  const headers = { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('cancel') };
  try {
    assert.equal((await fetch(url + '/chat', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' })).status, 401);
    assert.equal((await fetch(url + '/chat', { method: 'POST', headers: { ...headers, 'X-Internal-User-Token': token('other') }, body: '{}' })).status, 403);
    assert.equal((await fetch(url + '/chat', { method: 'POST', headers, body: '{}' })).status, 400);
    assert.equal((await fetch(url + '/chat', { method: 'POST', headers, body: JSON.stringify({ prompt: 'test', executionMode: 'ADMIN' }) })).status, 400);
    const response = await fetch(url + '/chat', { method: 'POST', headers, body: JSON.stringify({ prompt: 'wait' }) });
    assert.equal((await fetch(url + '/chat', { method: 'POST', headers, body: JSON.stringify({ prompt: 'again' }) })).status, 409);
    assert.equal((await fetch(url + '/cancel', { method: 'POST', headers })).status, 202);
    const events = []; for await (const event of sseMessages(response)) events.push(event);
    assert.ok(events.some(event => event.event === 'session.error' && event.data.includes('CANCELLED')));
    assert.ok(events.every(event => event.event !== 'session.completed'));
  } finally { await gateway.close(); await temp.cleanup(); }
});

test('HTTP SSE: one failed artifact callback preserves later uploads, the full answer and completion metrics', async t => {
  for (const failure of [500, 401, 'invalid-json'] as const) await t.test(String(failure), async t => {
    const temp = await temporaryDirectory();
    const uploaded: string[] = [];
    const logs: unknown[][] = [];
    t.mock.method(console, 'error', (...args: unknown[]) => { logs.push(args); });
    const jwt = token('partial-upload');
    const result = { text: '第一段完整回答。\n第二段翻译正文及结论。', promptTokens: 123, completionTokens: 456,
      steps: 7, llmMs: 81, toolMs: 32, ttftMs: 15, decodeMs: 66, cacheReadTokens: 42, contextWindow: 8192 };
    const upstream = await httpFixture((req, res) => {
      void readMultipartOutput(req).then(file => {
        assert.equal(req.headers['x-internal-user-token'], jwt);
        uploaded.push(file.fileName);
        assert.equal(file.content.toString('utf8'), file.fileName);
        if (uploaded.length === 1) {
          res.writeHead(typeof failure === 'number' ? failure : 200, { 'Content-Type': 'application/json' });
          res.end('invalid callback body ' + jwt + ' request-api-secret');
        } else res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ data: { fileId: 'oss-second' } }));
      });
    });
    const driver: HarnessRuntimeDriver = { mode: 'test', async run(context) {
      for (const name of ['a-first.txt', 'b-second.txt']) await context.sandbox.writeFile('/workspace/outputs/' + name, name);
      context.emit('assistant.delta', { delta: result.text });
      return result;
    } };
    const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver, sandboxMode: 'local' });
    gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
    const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
    try {
      const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/partial-upload/chat`, {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
        body: JSON.stringify({ prompt: '翻译并生成两个产物', mainAgent: { apiKey: 'request-api-secret' }, outputUploadCallback: upstream.url })
      });
      assert.equal(response.status, 200);
      const events: { event: string; data: Record<string, unknown> }[] = [];
      for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
      assert.deepEqual(uploaded, ['a-first.txt', 'b-second.txt']);
      const warning = events.find(event => event.event === 'plan.step');
      assert.equal(warning?.data.title, '产物回传失败：a-first.txt');
      assert.equal(warning?.data.status, 'FAILED');
      assert.equal(warning?.data.error, typeof failure === 'number' ? `Remote HTTP ${failure}` : 'Invalid output callback JSON');
      const outputs = events.filter(event => event.event === 'file.output');
      assert.equal(outputs.length, 1);
      assert.equal(outputs[0]?.data.fileName, 'b-second.txt');
      assert.equal(outputs[0]?.data.fileId, 'oss-second');
      assert.equal(events.some(event => event.event === 'session.error'), false);
      assert.equal(events.at(-1)?.event, 'session.completed');
      const completed = events.at(-1)!.data;
      assert.equal(completed.content, result.text);
      assert.equal(completed.status, 'SUCCESS');
      assert.ok(Array.isArray(completed.failedArtifacts) && completed.failedArtifacts.length === 1);
      assert.equal((completed.failedArtifacts as { fileName: string }[])[0]?.fileName, 'a-first.txt');
      for (const [key, value] of Object.entries(result)) if (key !== 'text') assert.equal(completed[key], value, key);
      assert.equal(typeof completed.messageId, 'string');
      assert.ok(Number(completed.costMs) >= 0);
      assert.equal(logs.length, 1);
      const diagnostics = JSON.stringify({ events, logs });
      for (const secret of [jwt, jwtSecret, 'request-api-secret']) assert.equal(diagnostics.includes(secret), false);
    } finally { await gateway.close(); await upstream.close(); await temp.cleanup(); }
  });
});

test('HTTP SSE: artifact read and collection failures preserve readable artifacts and the completed answer', async t => {
  for (const failure of ['oversized-file', 'symlink', 'upload-read', 'missing-directory', 'collection-rejection'] as const) await t.test(failure, async t => {
    const temp = await temporaryDirectory();
    const logs: unknown[][] = [];
    t.mock.method(console, 'error', (...args: unknown[]) => { logs.push(args); });
    const jwt = token('read-failure');
    const uploaded: string[] = [];
    const upstream = await httpFixture((req, res) => {
      void readMultipartOutput(req).then(file => {
        uploaded.push(file.fileName);
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ fileId: 'oss-readable' }));
      });
    });
    const driver: HarnessRuntimeDriver = { mode: 'test', async run(context) {
      await context.sandbox.writeFile('/workspace/outputs/b-readable.txt', 'readable');
      const badPath = join(context.sandbox.workspacePath, 'outputs/a-bad.txt');
      if (failure === 'oversized-file') await writeFile(badPath, Buffer.alloc(64));
      if (failure === 'symlink') await symlink(temp.root, badPath);
      if (failure === 'upload-read') {
        await context.sandbox.writeFile('/workspace/outputs/a-bad.txt', 'first');
        const openFileBlob = context.sandbox.openFileBlob!.bind(context.sandbox);
        context.sandbox.openFileBlob = async (path: string) => {
          if (path.endsWith('/a-bad.txt')) throw new Error('Read denied ' + jwt + ' request-api-secret');
          return openFileBlob(path);
        };
      }
      if (failure === 'missing-directory') await rm(join(context.sandbox.workspacePath, 'outputs'), { recursive: true });
      if (failure === 'collection-rejection') t.mock.method(context.sandbox, 'collectOutputFiles', async () => { throw new Error('Directory unavailable ' + jwt + ' request-api-secret'); });
      return { text: '完整翻译正文与最终结论', promptTokens: 12, completionTokens: 34 };
    } };
    const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root, maxFileBytes: 32 }), driver, sandboxMode: 'local' });
    gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
    const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
    try {
      const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/read-failure/chat`, {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
        body: JSON.stringify({ prompt: '生成产物', mainAgent: { apiKey: 'request-api-secret' }, outputUploadCallback: upstream.url })
      });
      const events: { event: string; data: Record<string, unknown> }[] = [];
      for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) as Record<string, unknown> });
      assert.equal(events.some(event => event.event === 'session.error'), false);
      const warnings = events.filter(event => event.event === 'plan.step');
      assert.equal(warnings.length, 1);
      assert.equal(warnings[0]?.data.status, 'FAILED');
      assert.match(String(warnings[0]?.data.title), /产物(读取|回传|收集)失败/);
      const outputs = events.filter(event => event.event === 'file.output');
      if (failure === 'missing-directory' || failure === 'collection-rejection') {
        assert.deepEqual(uploaded, []);
        assert.equal(outputs.length, 0);
      } else {
        assert.deepEqual(uploaded, ['b-readable.txt']);
        assert.equal(outputs.length, 1);
        assert.equal(outputs[0]?.data.fileId, 'oss-readable');
      }
      assert.equal(events.at(-1)?.event, 'session.completed');
      assert.equal(events.at(-1)?.data.content, '完整翻译正文与最终结论');
      assert.equal(events.at(-1)?.data.promptTokens, 12);
      assert.equal(events.at(-1)?.data.completionTokens, 34);
      assert.equal(logs.length, 1);
      const diagnostics = JSON.stringify({ events, logs });
      for (const secret of [jwt, jwtSecret, 'request-api-secret']) assert.equal(diagnostics.includes(secret), false);
    } finally { await gateway.close(); await upstream.close(); await temp.cleanup(); }
  });
});

test('HTTP: run deadline defaults to 30 minutes, accepts environment overrides and prioritizes explicit options', async t => {
  const previous = process.env.GATEWAY_RUN_TIMEOUT_MS;
  try {
    for (const [value, option, expected] of [
      [undefined, undefined, 1_800_000], ['2400000', undefined, 2_400_000], ['invalid', undefined, 1_800_000],
      ['0', undefined, 1_800_000], ['2147483648', undefined, 1_800_000], ['2400000', 60_000, 60_000]
    ] as const) await t.test(`${value ?? 'default'}/${option ?? 'env'}`, async t => {
      if (value === undefined) delete process.env.GATEWAY_RUN_TIMEOUT_MS; else process.env.GATEWAY_RUN_TIMEOUT_MS = value;
      const timers = t.mock.method(globalThis, 'setTimeout');
      const temp = await temporaryDirectory();
      const driver: HarnessRuntimeDriver = { mode: 'test', async run() { return { text: 'complete', promptTokens: 1, completionTokens: 2 }; } };
      const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver, sandboxMode: 'local', runTimeoutMs: option });
      gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
      const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
      try {
        const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/deadline/chat`, {
          method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('deadline') }, body: JSON.stringify({ prompt: 'test' })
        });
        const events = []; for await (const event of sseMessages(response)) events.push(event);
        assert.equal(events.at(-1)?.event, 'session.completed');
        assert.ok(timers.mock.calls.some(call => call.arguments[1] === expected), `deadline ${expected}ms was not scheduled`);
      } finally { await gateway.close(); await temp.cleanup(); }
    });
  } finally { if (previous === undefined) delete process.env.GATEWAY_RUN_TIMEOUT_MS; else process.env.GATEWAY_RUN_TIMEOUT_MS = previous; }
});

test('HTTP: Docker run leases protect long model waits and release on both completion and failure', async t => {
  for (const fail of [false, true]) await t.test(fail ? 'failure' : 'completion', async () => {
    const temp = await temporaryDirectory(); const command = join(temp.root, 'docker-fixture');
    await writeFile(command, '#!/bin/sh\ncase "$1" in\nrun) echo fixture-container ;;\nrm) echo removed ;;\nesac\n', { mode: 0o700 });
    const provider = new DockerSandboxProvider({ root: join(temp.root, 'pool'), command, idleTtlMs: 1000 });
    let workspacePath = '';
    const driver: HarnessRuntimeDriver = { mode: 'test', async run(context) {
      workspacePath = context.sandbox.workspacePath;
      await provider.cleanupIdle(Date.now() + 31 * 60_000);
      assert.equal((await stat(workspacePath)).isDirectory(), true);
      if (fail) throw new Error('Model failed');
      return { text: 'long translation completed', promptTokens: 1, completionTokens: 2 };
    } };
    const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: provider, driver, sandboxMode: 'docker' });
    gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
    const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
    try {
      const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/leased/chat`, {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('leased') }, body: JSON.stringify({ prompt: 'translate' })
      });
      const events = []; for await (const event of sseMessages(response)) events.push(event);
      assert.equal(events.at(-1)?.event, fail ? 'session.error' : 'session.completed');
      await provider.cleanupIdle(Date.now() + 31 * 60_000);
      await assert.rejects(stat(workspacePath), /ENOENT/);
    } finally { await gateway.close(); await temp.cleanup(); }
  });
});

test('HTTP SSE: run timeout reports TIMEOUT code instead of CANCELLED', async () => {
  const temp = await temporaryDirectory();
  const driver: HarnessRuntimeDriver = { mode: 'test', async run(context) {
    await new Promise((_, reject) => {
      context.signal.addEventListener('abort', () => reject(new Error('aborted')), { once: true });
    });
    return { text: '', promptTokens: 0, completionTokens: 0 };
  } };
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver, sandboxMode: 'local', runTimeoutMs: 60 });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  try {
    const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/timeout-case/chat`, {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('timeout-case') },
      body: JSON.stringify({ prompt: 'slow task' })
    });
    const events: { event: string; data: Record<string, unknown> }[] = [];
    for await (const event of sseMessages(response)) events.push({ event: event.event, data: JSON.parse(event.data) as Record<string, unknown> });
    const err = events.find(e => e.event === 'session.error');
    assert.ok(err);
    assert.equal(err.data.code, 'TIMEOUT');
    assert.equal(err.data.reason, 'TIMEOUT');
  } finally { await gateway.close(); await temp.cleanup(); }
});

test('Security & Usage: fail-closed high-risk approval without askUser, READ_ONLY blocks memory writes, and usageBreakdown propagates', async () => {
  const temp = await temporaryDirectory();
  const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const receivedTools: string[][] = [];
  let llmStep = 0;
  const llm = await httpFixture((req, res) => {
    let body = '';
    req.on('data', chunk => { body += String(chunk); });
    req.on('end', () => {
      const parsed = JSON.parse(body) as { tools?: { function?: { name?: string } }[]; messages?: { role: string; content: string }[] };
      const names = (parsed.tools ?? []).map(t => t.function?.name ?? '');
      receivedTools.push(names);
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      const idx = ++llmStep;
      if (idx === 1) {
        // Depth 1 subagent attempts high-risk rm -rf /workspace (must be fail-closed!)
        res.end(`data: ${JSON.stringify({ choices: [{ delta: { tool_calls: [{ index: 0, id: 'c1', function: { name: 'script_exec', arguments: JSON.stringify({ argv: ['sh', '-c', 'rm -rf /workspace'] }) } }] }, finish_reason: 'tool_calls' }], usage: { prompt_tokens: 100, completion_tokens: 20 } })}\n\ndata: [DONE]\n\n`);
      } else {
        const lastTool = parsed.messages?.at(-1)?.content ?? '';
        res.end(`data: ${JSON.stringify({ choices: [{ delta: { content: 'RESULT:' + lastTool }, finish_reason: 'stop' }], usage: { prompt_tokens: 110, completion_tokens: 30, prompt_tokens_details: { cached_tokens: 50 } } })}\n\ndata: [DONE]\n\n`);
      }
    });
  });
  try {
    const driver = new EmbeddedOrchestratorDriver({ mode: 'embedded', apiKey: 'test-key', baseUrl: llm.url });
    const sandbox = await provider.create('101', 'sec-test');
    const breakdown: unknown[] = [];
    const subResult = await driver.run({
      sessionId: 'sec-test',
      claims: { userId: '101', deptId: null, roleIds: [], sessionId: 'sec-test', traceId: 't1', iat: 0, exp: 9999999999, iss: issuer },
      jwt: token('sec-test'),
      sandbox,
      sandboxProvider: provider,
      signal: new AbortController().signal,
      emit: () => undefined,
      depth: 1,
      onUsage: item => breakdown.push(item),
      request: {
        prompt: 'clean workspace',
        inputFiles: [],
        mainAgent: { model: 'test-model' },
        authorizedSkills: [],
        authorizedMcpServers: [],
        authorizedSubagents: []
      }
    });
    assert.match(subResult.text, /已默认拒绝该高危操作/);
    assert.equal(subResult.promptTokens, 210);
    assert.equal(subResult.completionTokens, 50);

    // READ_ONLY mode must exclude memory_save/update/delete while keeping memory_search
    llmStep = 10;
    const roResult = await driver.run({
      sessionId: 'sec-test',
      claims: { userId: '101', deptId: null, roleIds: [], sessionId: 'sec-test', traceId: 't2', iat: 0, exp: 9999999999, iss: issuer },
      jwt: token('sec-test'),
      sandbox,
      sandboxProvider: provider,
      signal: new AbortController().signal,
      emit: () => undefined,
      depth: 0,
      request: {
        prompt: 'read only check',
        executionMode: 'READ_ONLY',
        inputFiles: [],
        memoryEnabled: true,
        memoryCallback: llm.url + '/mem',
        mainAgent: { model: 'test-model' },
        authorizedSkills: [],
        authorizedMcpServers: [],
        authorizedSubagents: []
      }
    });
    assert.ok(roResult.text.startsWith('RESULT:'));
    const roTools = receivedTools.at(-1) ?? [];
    assert.ok(roTools.includes('memory_search'));
    assert.equal(roTools.includes('memory_save'), false);
    assert.equal(roTools.includes('memory_update'), false);
    assert.equal(roTools.includes('memory_delete'), false);
    assert.equal(roTools.includes('file_write'), false);
    assert.equal(roTools.includes('script_exec'), false);
  } finally { await llm.close(); await provider.close(); await temp.cleanup(); }
});

test('HTTP SSE: output callback without valid fileId is treated as failedArtifact instead of sha256 fallback', async () => {
  const temp = await temporaryDirectory();
  const jwt = token('missing-fileid');
  const upstream = await httpFixture((req, res) => {
    void readMultipartOutput(req).then(() => {
      res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ code: 200, data: {} }));
    });
  });
  const driver: HarnessRuntimeDriver = {
    mode: 'test',
    async run(context) {
      await context.sandbox.writeFile('/workspace/outputs/doc.txt', 'hello');
      return { text: 'done', promptTokens: 5, completionTokens: 5 };
    }
  };
  const gateway = createGateway({
    jwt: { secret: jwtSecret, issuer },
    sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }),
    driver,
    sandboxMode: 'local'
  });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  try {
    const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/missing-fileid/chat`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
      body: JSON.stringify({ prompt: 'generate', outputUploadCallback: upstream.url })
    });
    const events: { event: string; data: Record<string, unknown> }[] = [];
    for await (const msg of sseMessages(response)) events.push({ event: msg.event, data: JSON.parse(msg.data) as Record<string, unknown> });
    assert.equal(events.filter(e => e.event === 'file.output').length, 0);
    const completed = events.find(e => e.event === 'session.completed')?.data;
    assert.ok(completed && Array.isArray(completed.failedArtifacts) && completed.failedArtifacts.length === 1);
    assert.equal((completed.failedArtifacts as { fileName: string }[])[0]?.fileName, 'doc.txt');
  } finally { await gateway.close(); await upstream.close(); await temp.cleanup(); }
});
