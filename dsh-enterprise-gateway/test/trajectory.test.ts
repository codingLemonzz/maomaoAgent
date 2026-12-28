import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { spawn } from 'node:child_process';
import { stat } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseChatRequest } from '../src/server.js';
import { HttpError, type ChatRequest, type EventType } from '../src/types.js';
import { EmbeddedOrchestratorDriver, summarizeMcpResult } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import { httpFixture, issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';
import type { RunContext } from '../src/harness/HarnessRuntimeDriver.js';

interface TraceEvent { event: EventType; data: Record<string, unknown> }
async function runFixture(request: Partial<ChatRequest> = {}): Promise<{ context: RunContext; events: TraceEvent[]; close(): Promise<void> }> {
  const temp = await temporaryDirectory();
  const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const sandbox = await provider.create('101', 'trace');
  const jwt = token('trace');
  const events: TraceEvent[] = [];
  const context: RunContext = { sessionId: 'trace', jwt, claims: verifyInternalJwt(jwt, 'trace', { secret: jwtSecret, issuer }), sandbox, sandboxProvider: provider,
    request: { prompt: '分析附件', inputFiles: [], mainAgent: {}, authorizedSkills: [], authorizedMcpServers: [], authorizedSubagents: [], ...request },
    signal: new AbortController().signal, emit: (event, data) => { events.push({ event, data }); } };
  return { context, events, async close() { await provider.close(); await temp.cleanup(); } };
}
function assertTiming(data: Record<string, unknown>): void {
  assert.equal(typeof data.spanId, 'string'); assert.equal(typeof data.startedAt, 'number'); assert.equal(typeof data.completedAt, 'number');
  assert.equal(data.durationMs, Number(data.completedAt) - Number(data.startedAt)); assert.ok(Number(data.durationMs) >= 0);
}

test('Execution mode: defaults to workspace write, admits READ_ONLY and rejects invalid values with HTTP 400', () => {
  assert.equal(parseChatRequest({ prompt: 'test' }).executionMode, 'WORKSPACE_WRITE');
  assert.equal(parseChatRequest({ prompt: 'test', executionMode: 'READ_ONLY' }).executionMode, 'READ_ONLY');
  for (const executionMode of [null, false, '', 'read_only', 'ADMIN']) assert.throws(() => parseChatRequest({ prompt: 'test', executionMode }),
    error => error instanceof HttpError && error.status === 400);
});

test('Main agent: MCP codes accepts omitted and string arrays, rejects other values with HTTP 400', () => {
  for (const mcpCodes of [undefined, [], ['doc-parser']]) {
    assert.deepEqual(parseChatRequest({ prompt: 'test', mainAgent: { mcpCodes } }).mainAgent.mcpCodes, mcpCodes);
  }
  for (const mcpCodes of [null, false, 'doc-parser', {}, [1], ['doc-parser', null]]) {
    assert.throws(() => parseChatRequest({ prompt: 'test', mainAgent: { mcpCodes } }), { status: 400 });
  }
});

test('Embedded step limit: defaults to 80, parses positive integers, clamps environment to 200 and prioritizes options', async t => {
  const fixture = await runFixture();
  let requests = 0;
  t.mock.method(globalThis, 'fetch', async () => {
    requests++;
    return new Response(`data: ${JSON.stringify({ choices: [{ delta: { tool_calls: [{ index: 0, id: `step-${requests}`,
      function: { name: 'plan_step', arguments: '{"title":"处理中"}' } }] }, finish_reason: 'tool_calls' }] })}\n\ndata: [DONE]\n\n`);
  });
  const previous = process.env.LLM_MAX_STEPS;
  try {
    for (const [env, maxSteps, expected] of [
      [undefined, undefined, 80], ['3', undefined, 3], [' 5 ', undefined, 5], ['1', undefined, 1],
      ['200', undefined, 200], ['201', undefined, 200], ['99999999999999999999', undefined, 200],
      ['0', undefined, 80], ['-1', undefined, 80], ['1.5', undefined, 80], ['12oops', undefined, 80],
      ['', undefined, 80], ['Infinity', undefined, 80], ['NaN', undefined, 80], ['1e2', undefined, 80],
      ['1', 4, 4], ['200', 2, 2]
    ] as const) {
      if (env === undefined) delete process.env.LLM_MAX_STEPS; else process.env.LLM_MAX_STEPS = env;
      requests = 0; fixture.events.length = 0;
      await assert.rejects(new EmbeddedOrchestratorDriver({ apiKey: 'fixture', maxSteps }).run(fixture.context), /exceeded tool iteration limit/);
      assert.equal(requests, expected, `LLM_MAX_STEPS=${env}, options.maxSteps=${maxSteps}`);
      assert.equal(fixture.events.filter(event => event.event === 'model.step.completed').length, expected);
    }
  } finally {
    if (previous === undefined) delete process.env.LLM_MAX_STEPS; else process.env.LLM_MAX_STEPS = previous;
    await fixture.close();
  }
});

test('MCP summaries: unwrap text JSON or direct objects, preserve zero progress and redact signed URLs before clipping', () => {
  const status = { status: 'running', stage: '渲染 PDF 图片', progress: 40, task_id: '56ca4ecc-1234' };
  const expected = '状态: running · 阶段: 渲染 PDF 图片 · 进度: 40% · 任务: 56ca4ecc-1234';
  assert.equal(summarizeMcpResult(status), expected);
  assert.equal(summarizeMcpResult({ data: status }), expected);
  assert.equal(summarizeMcpResult({ content: [{ type: 'text', text: JSON.stringify({ data: status }) }] }), expected);
  assert.equal(summarizeMcpResult({ content: [{ type: 'text', text: '说明' }, { type: 'text', text: JSON.stringify(status) }] }), expected);
  assert.equal(summarizeMcpResult({ data: { progress: 0, job_id: 'job-1', message: '已提交', error: { message: '等待重试' } } }),
    '进度: 0% · 作业: job-1 · 消息: 已提交 · 错误: 等待重试');
  const url = 'https://storage.test/a.pdf?opaque=' + 'x'.repeat(600) + '&X-Amz-Signature=secret';
  assert.equal(summarizeMcpResult({ content: [{ type: 'text', text: JSON.stringify({ data: { progress: '40%', message: url } }) }] }),
    '进度: 40% · 消息: https://storage.test/a.pdf?<redacted>');
  for (const result of [null, undefined, [], 'text', { content: [null, { type: 'text', text: '{bad json' }] }, { data: { output: 'done' } }]) {
    assert.equal(summarizeMcpResult(result), undefined);
  }
});

test('Progress streaming: separates tool-round content from final text and injects Chinese language, progress and tool descriptions', async t => {
  const fixture = await runFixture({ inputFiles: [{ fileId: '1', fileName: 'a.pdf', downloadUrl: 'http://unused/input' }],
    filePresignCallback: 'http://unused/sign', authorizedMcpServers: [{ mcpCode: 'doc-parser', endpoint: 'http://unused/mcp' }] });
  let requests = 0;
  t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
    const body = JSON.parse(String(init.body));
    const system = body.messages[0].content;
    assert.match(system, /语言要求：请始终使用简体中文进行内部思考（thinking\/reasoning）和对外回复，除非用户明确要求使用其他语言。/);
    assert.match(system, /进度播报要求：.*请调用 plan_step.*不要长时间静默。/);
    assert.equal(body.tools.length, 13);
    assert.ok(body.tools.some((tool: { function: { name: string } }) => tool.function.name === 'mcp_fetch_file'));
    assert.ok(body.tools.some((tool: { function: { name: string } }) => tool.function.name === 'mcp_poll_until'));
    for (const tool of body.tools) assert.match(tool.function.description, /[\u4e00-\u9fff]/);
    requests++;
    const frames: unknown[] = requests === 1 ? [
      { choices: [{ delta: { content: '已提交翻译任务' } }] },
      { choices: [{ delta: { content: '，进度 0%' } }] }
    ] : requests === 2 ? [{ choices: [{ delta: { reasoning_content: '继续查询进度' } }] }] : [];
    frames.push({ choices: [{ delta: requests <= 2 ? { tool_calls: [{ index: 0, id: `progress-${requests}`,
      function: { name: 'plan_step', arguments: '{"title":"翻译处理中"}' } }] } : { content: '翻译完成。' },
      finish_reason: requests <= 2 ? 'tool_calls' : 'stop' }] });
    return new Response(frames.map(frame => `data: ${JSON.stringify(frame)}\n\n`).join('') + 'data: [DONE]\n\n');
  });
  try {
    const result = await new EmbeddedOrchestratorDriver({ apiKey: 'fixture', maxSteps: 3 }).run(fixture.context);
    const deltas = fixture.events.filter(event => event.event === 'assistant.delta').map(event => event.data.delta);
    assert.deepEqual(deltas, ['已提交翻译任务', '，进度 0%', '\n\n', '翻译完成。']);
    assert.equal(result.text, '已提交翻译任务，进度 0%\n\n翻译完成。');
    assert.equal(result.content, deltas.join(''));
    const separator = fixture.events.findIndex(event => event.event === 'assistant.delta' && event.data.delta === '\n\n');
    assert.equal(fixture.events[separator - 1]?.event, 'model.step.completed');
    assert.equal(fixture.events[separator + 1]?.event, 'tool.started');
  } finally { await fixture.close(); }
});

test('Main agent: rejects invalid override types and unsafe endpoints before calling the model', async () => {
  for (const mainAgent of [{ baseUrl: 42 }, { apiKey: ['secret'] }, { apiKey: null },
    ...[null, '4096', 0, -1, 1.5, Number.MAX_SAFE_INTEGER + 1].map(contextWindow => ({ contextWindow }))]) {
    assert.throws(() => parseChatRequest({ prompt: 'test', mainAgent }), { status: 400 });
  }
  const fixture = await runFixture();
  const driver = new EmbeddedOrchestratorDriver({ apiKey: 'fixture' });
  try {
    for (const baseUrl of ['file:///tmp/model', 'https://user:password@localhost/v1', 'http://user@localhost']) {
      assert.throws(() => parseChatRequest({ prompt: 'test', mainAgent: { baseUrl } }), { status: 400 });
      fixture.context.request.mainAgent = { baseUrl };
      await assert.rejects(driver.run(fixture.context), { status: 400 });
    }
    assert.ok(fixture.events.every(event => event.event !== 'model.step.started'));
  } finally { await fixture.close(); }
});

test('Main agent: missing and blank overrides fall back to driver options, then environment and a safe context default', async () => {
  const fixture = await runFixture();
  const requests: [string | undefined, string | undefined][] = [];
  const remote = await httpFixture((req, res) => {
    requests.push([req.url, req.headers.authorization]);
    res.end('data: {"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}\n\n');
  });
  const previous = { LLM_BASE_URL: process.env.LLM_BASE_URL, LLM_API_KEY: process.env.LLM_API_KEY, LLM_CONTEXT_WINDOW: process.env.LLM_CONTEXT_WINDOW };
  try {
    Object.assign(process.env, { LLM_BASE_URL: remote.url + '/env', LLM_API_KEY: 'env-secret', LLM_CONTEXT_WINDOW: '32768' });
    const driver = new EmbeddedOrchestratorDriver({ baseUrl: remote.url + '/options', apiKey: 'options-secret' });
    assert.equal((await driver.run(fixture.context)).contextWindow, 32768);
    fixture.context.request = parseChatRequest({ prompt: 'test', mainAgent: { baseUrl: '  ', apiKey: ' \t ' } });
    assert.equal((await driver.run(fixture.context)).contextWindow, 32768);
    const fromEnv = new EmbeddedOrchestratorDriver({ baseUrl: '', apiKey: '' });
    fixture.context.request.mainAgent.contextWindow = 1.5;
    assert.equal((await fromEnv.run(fixture.context)).contextWindow, 32768);
    process.env.LLM_CONTEXT_WINDOW = '-1';
    fixture.context.request.mainAgent.contextWindow = Number.MAX_SAFE_INTEGER + 1;
    assert.equal((await fromEnv.run(fixture.context)).contextWindow, 131072);
    assert.deepEqual(requests, [
      ['/options/chat/completions', 'Bearer options-secret'], ['/options/chat/completions', 'Bearer options-secret'],
      ['/env/chat/completions', 'Bearer env-secret'], ['/env/chat/completions', 'Bearer env-secret']
    ]);
    assert.doesNotMatch(JSON.stringify(fixture.events), /options-secret|env-secret/);
  } finally {
    for (const [key, value] of Object.entries(previous)) {
      if (value === undefined) delete process.env[key]; else process.env[key] = value;
    }
    await fixture.close(); await remote.close();
  }
});

test('READ_ONLY: removes write/exec from model schema and blocks hostile tool calls while tracking timing, cache snapshots and tool failures', async () => {
  const fixture = await runFixture({ executionMode: 'READ_ONLY', inputFiles: [{ fileName: 'data.csv', downloadUrl: 'http://unused/input' }], mainAgent: { model: 'trace-model' } });
  await fixture.context.sandbox.writeFile('uploads/data.csv', 'name,value\nA,1\n');
  fixture.context.allowedTools = ['file_read', 'file_list', 'file_write', 'script_exec'];
  let requests = 0;
  const remote = await httpFixture((req, res) => {
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      requests++;
      const payload = JSON.parse(body) as { tools: { function: { name: string } }[]; messages: { role: string; content: string }[] };
      const admitted = payload.tools.map(tool => tool.function.name);
      assert.deepEqual(admitted, ['file_read', 'file_list']); assert.match(payload.messages[0]!.content, /只读分析模式.*禁止写文件或执行脚本/);
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      const emit = (data: unknown): void => { res.write(`data: ${JSON.stringify(data)}\n\n`); };
      if (requests === 1) {
        emit({ choices: [{ delta: { reasoning_content: '只读权限判断' } }] });
        const calls = [
          ['file_write', { path: 'outputs/denied.txt', content: 'denied' }],
          ['script_exec', { argv: [process.execPath, '-e', "require('fs').writeFileSync('outputs/exec-denied.txt','denied')"] }],
          ['file_read', { path: 'uploads/data.csv' }], ['file_list', { path: 'uploads' }]
        ];
        emit({ choices: [{ delta: { tool_calls: calls.map(([name, args], index) => ({ index, id: `call-${index}`, function: { name, arguments: JSON.stringify(args) } })) }, finish_reason: 'tool_calls' }],
          usage: { prompt_tokens: 12, completion_tokens: 2, prompt_tokens_details: { cached_tokens: 4 }, prompt_cache_hit_tokens: 99 } });
        emit({ choices: [], usage: { prompt_tokens: 12, completion_tokens: 2, prompt_tokens_details: { cached_tokens: 4 } } });
      } else {
        assert.equal(payload.messages.filter(message => message.role === 'tool' && message.content.includes('not authorized')).length, 2);
        emit({ choices: [{ delta: { content: '只读分析完成' }, finish_reason: 'stop' }], usage: { prompt_tokens: 18, completion_tokens: 3, prompt_cache_hit_tokens: 6 } });
      }
      res.end('data: [DONE]\n\n');
    });
  });
  const previousWindow = process.env.LLM_CONTEXT_WINDOW;
  process.env.LLM_CONTEXT_WINDOW = '65536';
  try {
    const result = await new EmbeddedOrchestratorDriver({ apiKey: 'fixture', baseUrl: remote.url }).run(fixture.context);
    assert.equal(result.steps, 2); assert.equal(result.promptTokens, 30); assert.equal(result.completionTokens, 5); assert.equal(result.cacheReadTokens, 10); assert.equal(result.cacheReadReported, true); assert.equal(result.contextWindow, 65536);
    assert.deepEqual(await fixture.context.sandbox.listFiles('outputs'), []);
    const injected = fixture.events.filter(event => event.event === 'context.injected'); assert.equal(injected.length, 1);
    assert.deepEqual(injected[0]?.data.inputFiles, ['/workspace/uploads/data.csv']); assert.equal(injected[0]?.data.executionMode, 'READ_ONLY');
    const starts = fixture.events.filter(event => event.event === 'model.step.started');
    const completed = fixture.events.filter(event => event.event === 'model.step.completed'); assert.equal(completed.length, 2);
    assert.equal(completed[0]?.data.cacheReadReported, true);
    assert.equal(completed[1]?.data.cacheReadReported, true);
    for (const [index, step] of completed.entries()) {
      assertTiming(step.data); assert.equal(step.data.spanId, starts[index]?.data.spanId); assert.equal(step.data.stepIndex, index + 1); assert.equal(step.data.model, 'trace-model');
      assert.ok(Number(step.data.firstTokenAt) >= Number(step.data.startedAt));
      assert.equal(step.data.ttftMs, Number(step.data.firstTokenAt) - Number(step.data.startedAt));
      assert.equal(step.data.decodeMs, Number(step.data.completedAt) - Number(step.data.firstTokenAt));
    }
    assert.equal(completed[0]?.data.thinkingPreview, '只读权限判断'); assert.equal(completed[0]?.data.toolCallCount, 4);
    assert.equal(completed[1]?.data.textPreview, '只读分析完成');
    for (const [metric, field] of [['llmMs', 'durationMs'], ['ttftMs', 'ttftMs'], ['decodeMs', 'decodeMs']] as const) assert.equal(result[metric], completed.reduce((sum, event) => sum + Number(event.data[field]), 0));
    const tools = fixture.events.filter(event => event.event === 'tool.completed'); assert.equal(tools.length, 4);
    for (const event of tools) { assertTiming(event.data); assert.equal(event.data.parentSpanId, completed[0]?.data.spanId); }
    assert.deepEqual(tools.map(event => event.data.status), ['FAILED', 'FAILED', 'SUCCESS', 'SUCCESS']);
    assert.equal(result.toolMs, tools.reduce((sum, event) => sum + Number(event.data.durationMs), 0));
  } finally {
    if (previousWindow === undefined) delete process.env.LLM_CONTEXT_WINDOW; else process.env.LLM_CONTEXT_WINDOW = previousWindow;
    await remote.close(); await fixture.close();
  }
});

test('Embedded trajectory: all eight tools link to a model step, special events reuse spans and nonzero scripts are FAILED', async () => {
  let requests = 0;
  const remote = await httpFixture((req, res) => {
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const rpc = JSON.parse(body) as { id: string; method: string };
      if (req.url === '/mcp') {
        if (rpc.method === 'notifications/initialized') { res.writeHead(202).end(); return; }
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ jsonrpc: '2.0', id: rpc.id,
          result: rpc.method === 'initialize' ? { capabilities: {} } : { content: [{ type: 'text', text: 'mcp-result' }] } })); return;
      }
      if (req.url === '/delegate') { res.writeHead(200, { 'Content-Type': 'text/event-stream' }); res.end('event: session.completed\ndata: {"summary":"delegated"}\n\n'); return; }
      requests++; res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      const calls = [
        ['skill_load', { skillKey: 'data-analysis' }], ['plan_step', { title: '读取、分析、汇总' }], ['file_read', { path: 'uploads/data.csv' }],
        ['file_write', { path: 'outputs/written.txt', content: 'written' }], ['file_list', { path: 'outputs' }],
        ['script_exec', { argv: [process.execPath, '-e', "console.error('script failed');process.exit(3)"] }],
        ['mcp_call', { mcpCode: 'erp', toolName: 'query', arguments: {} }], ['subagent_delegate', { agentCode: 'writer', prompt: '整理摘要' }]
      ];
      res.end(`data: ${JSON.stringify({ choices: [{ delta: requests === 1 ? { tool_calls: calls.map(([name, args], index) => ({ index, id: `all-${index}`, function: { name, arguments: JSON.stringify(args) } })) } : { content: '工具调用已汇总' }, finish_reason: requests === 1 ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
    });
  });
  const fixture = await runFixture({ authorizedSkills: [{ skillKey: 'data-analysis', skillMd: '# Analyze', description: '分析' }],
    authorizedMcpServers: [{ mcpCode: 'erp', endpoint: remote.url + '/mcp' }],
    authorizedSubagents: [{ agentCode: 'writer', type: 'EXTERNAL', protocol: 'HTTP_SSE', endpoint: remote.url + '/delegate' }] });
  await fixture.context.sandbox.writeFile('uploads/data.csv', '1,2\n');
  try {
    const result = await new EmbeddedOrchestratorDriver({ apiKey: 'fixture', baseUrl: remote.url }).run(fixture.context);
    assert.equal(result.steps, 2); assert.equal(result.contextWindow, 131072);
    const completed = fixture.events.filter(event => event.event === 'tool.completed'); assert.equal(completed.length, 8);
    const step = fixture.events.find(event => event.event === 'model.step.started')!;
    for (const event of completed) {
      assertTiming(event.data); assert.equal(event.data.parentSpanId, step.data.spanId);
      const start = fixture.events.find(start => ['tool.started', 'script.started', 'subagent.started'].includes(start.event) && start.data.spanId === event.data.spanId);
      assert.ok(start); assert.equal(start.data.startedAt, event.data.startedAt); assert.equal(start.data.parentSpanId, step.data.spanId);
    }
    const script = completed.find(event => event.data.toolName === 'script_exec')!;
    assert.equal(script.data.status, 'FAILED'); assert.equal(script.data.exitCode, 3);
    assert.ok(fixture.events.some(event => event.event === 'script.output' && event.data.spanId === script.data.spanId));
    for (const [eventName, toolName] of [['skill.loaded', 'skill_load'], ['plan.step', 'plan_step'], ['subagent.finished', 'subagent_delegate']] as const) {
      const event = fixture.events.find(event => event.event === eventName)!; assertTiming(event.data);
      assert.equal(event.data.spanId, completed.find(tool => tool.data.toolName === toolName)?.data.spanId); assert.equal(event.data.parentSpanId, step.data.spanId);
    }
    const subagent = fixture.events.find(event => event.event === 'subagent.finished')!; assert.equal(subagent.data.inputSummary, '整理摘要');
    assert.equal((await fixture.context.sandbox.readFile('outputs/written.txt')).toString(), 'written');
  } finally { await fixture.close(); await remote.close(); }
});

test('Mock READ_ONLY: CONFIG descendants inherit the mode and retain their own nested span relationships', async () => {
  const fixture = await runFixture({ executionMode: 'READ_ONLY', inputFiles: [{ fileName: 'data.csv', downloadUrl: 'http://unused/input' }],
    authorizedSubagents: [{ agentCode: 'child', type: 'CONFIG', shareSandbox: true, allowedTools: ['file_write', 'script_exec', 'file_read', 'file_list'] }] });
  await fixture.context.sandbox.writeFile('uploads/data.csv', '1,2\n');
  try {
    const result = await new EmbeddedOrchestratorDriver({ mode: 'mock' }).run(fixture.context);
    assert.equal(result.steps, 2); assert.equal(result.promptTokens, 0);
    const injected = fixture.events.filter(event => event.event === 'context.injected'); assert.equal(injected.length, 2);
    assert.ok(injected.every(event => event.data.executionMode === 'READ_ONLY'));
    assert.deepEqual(await fixture.context.sandbox.listFiles('outputs'), []);
    assert.ok(fixture.events.filter(event => event.event === 'tool.completed').every(event => !['file_write', 'script_exec'].includes(String(event.data.toolName))));
    const childSteps = new Set(fixture.events.filter(event => event.event === 'model.step.started' && event.data.agentCode === 'child').map(event => event.data.spanId));
    const childTools = fixture.events.filter(event => event.event === 'tool.completed' && event.data.agentCode === 'child'); assert.ok(childTools.length > 0);
    assert.ok(childTools.every(event => childSteps.has(event.data.parentSpanId)));
  } finally { await fixture.close(); }
});

test('Cache reporting: marks cacheReadReported=false when upstream usage omits cached token fields', async () => {
  const remote = await httpFixture((_req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.end(`data: ${JSON.stringify({ choices: [{ delta: { content: 'ok' }, finish_reason: 'stop' }], usage: { prompt_tokens: 1058, completion_tokens: 16 } })}\n\ndata: [DONE]\n\n`);
  });
  const fixture = await runFixture();
  try {
    const result = await new EmbeddedOrchestratorDriver({ apiKey: 'fixture', baseUrl: remote.url }).run(fixture.context);
    assert.equal(result.cacheReadTokens, 0);
    assert.equal(result.cacheReadReported, false);
    const completed = fixture.events.find(event => event.event === 'model.step.completed')!;
    assert.equal(completed.data.cacheReadReported, false);
  } finally { await fixture.close(); await remote.close(); }
});

test('Model failure: emits a completed FAILED span with no-token TTFT fallback', async () => {
  const remote = await httpFixture((_req, res) => { res.writeHead(503).end(); });
  const fixture = await runFixture();
  try {
    await assert.rejects(new EmbeddedOrchestratorDriver({ apiKey: 'fixture', baseUrl: remote.url }).run(fixture.context), /HTTP 503/);
    const completed = fixture.events.find(event => event.event === 'model.step.completed')!; assertTiming(completed.data);
    assert.equal(completed.data.status, 'FAILED'); assert.equal(completed.data.ttftMs, completed.data.durationMs); assert.equal(completed.data.decodeMs, 0);
    assert.equal(completed.data.spanId, fixture.events.find(event => event.event === 'model.step.started')?.data.spanId);
  } finally { await fixture.close(); await remote.close(); }
});

test('Gateway main: starts from / using an absolute tmpdir sandbox default', async () => {
  const temp = await temporaryDirectory();
  const env: NodeJS.ProcessEnv = { ...process.env, TMPDIR: temp.root, INTERNAL_JWT_SECRET: jwtSecret, HOST: '127.0.0.1', PORT: '0', DSH_RUNTIME_MODE: 'mock', SANDBOX_MODE: 'local' };
  delete env.SANDBOX_ROOT;
  const child = spawn(process.execPath, [fileURLToPath(new URL('../src/main.js', import.meta.url))], { cwd: '/', env, stdio: ['ignore', 'pipe', 'pipe'] });
  const closed = once(child, 'close');
  let timer: NodeJS.Timeout | undefined;
  try {
    await new Promise<void>((resolve, reject) => {
      timer = setTimeout(() => reject(new Error('Gateway did not start')), 5000);
      child.stdout.on('data', (data: Buffer) => { if (data.toString().includes('dsh-enterprise-gateway listening')) resolve(); });
      child.once('error', reject); child.once('exit', code => { if (code) reject(new Error(`Gateway exited: ${code}`)); });
    });
    assert.equal((await stat(join(temp.root, 'dsh-sandboxes'))).isDirectory(), true);
  } finally { clearTimeout(timer); child.kill('SIGTERM'); await closed; await temp.cleanup(); }
});
