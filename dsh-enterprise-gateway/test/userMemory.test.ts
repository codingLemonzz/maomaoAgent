import test, { type TestContext } from 'node:test';
import assert from 'node:assert/strict';
import { createGateway, parseChatRequest, readBody } from '../src/server.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { sseMessages } from '../src/transport.js';
import type { ChatRequest, UserMemory } from '../src/types.js';
import type { RunContext } from '../src/harness/HarnessRuntimeDriver.js';
import { issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';
import { memoryHttpFixture } from './memoryTestTransport.js';

const memories: UserMemory[] = [
  { id: '9007199254740993', category: 'PROJECT', tier: 'CORE', content: '负责长期材料规格项目', pinned: true },
  { id: '10', category: 'PREFERENCE', tier: 'CORE', content: '默认输出中文表头和汇总行' },
  { id: '2', category: 'RULE', tier: 'CORE', content: '报告中说明验证范围' }
];
const memoryTools = ['memory_save', 'memory_update', 'memory_delete', 'memory_search'];
interface ModelRequest {
  model: string;
  tools: { function: { name: string; parameters: { additionalProperties: boolean; properties: Record<string, unknown> } } }[];
  messages: { role: string; content: string; tool_call_id?: string }[];
}

async function memoryGateway(t: TestContext, reply: (request: ModelRequest) => [string, unknown][]) {
  const temp = await temporaryDirectory();
  const requests: ModelRequest[] = [];
  const model = memoryHttpFixture(t, async (req, res) => {
    assert.equal(req.headers.authorization, 'Bearer memory-model-key');
    const request = await readBody(req, 1024 * 1024) as ModelRequest;
    requests.push(request);
    const calls = reply(request);
    const delta = calls.length ? { tool_calls: calls.map(([name, args], index) => ({ index, id: `call-${requests.length}-${index}`,
      function: { name, arguments: JSON.stringify(args) } })) } : { content: '已完成' };
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.end(`data: ${JSON.stringify({ choices: [{ delta, finish_reason: calls.length ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
  });
  const driver = new EmbeddedOrchestratorDriver({ maxSteps: 5 });
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxMode: 'local',
    sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver });
  t.after(async () => { await gateway.close(); await model.close(); await temp.cleanup(); });
  const server = memoryHttpFixture(t, gateway.server.listeners('request')[0] as Parameters<typeof memoryHttpFixture>[1]);
  const jwt = token('memory');
  return { driver, requests, jwt, async chat(body: Partial<ChatRequest> = {}) {
    const response = await fetch(server.url + '/internal/v1/sessions/memory/chat', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
      body: JSON.stringify({ prompt: '请记住我的偏好', ...body,
        mainAgent: { model: 'parent', baseUrl: model.url, apiKey: 'memory-model-key', ...body.mainAgent } })
    });
    assert.equal(response.status, 200);
    const events: { event: string; data: Record<string, unknown> }[] = [];
    for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) });
    assert.equal(events.at(-1)?.event, 'session.completed', String(events.at(-1)?.data.message));
    return events;
  } };
}

test('Memory input: validates optional switches, callback URL, every memory field and collection bounds', () => {
  assert.equal(parseChatRequest({ prompt: 'test' }).memoryEnabled, undefined);
  const request = parseChatRequest({ prompt: 'test', memoryEnabled: true, memoryCallback: 'https://control.test/memory', userMemories: memories });
  assert.equal(request.memoryEnabled, true);
  assert.equal(request.memoryCallback, 'https://control.test/memory');
  assert.deepEqual(request.userMemories, memories);
  assert.equal(parseChatRequest({ prompt: 'test', memoryEnabled: false, userMemories: [] }).memoryEnabled, false);
  const invalid: Record<string, unknown>[] = [
    ...[null, 0, 1, 'true', {}, []].map(memoryEnabled => ({ memoryEnabled })),
    ...[null, false, '', ' ', 'not-a-url', 'file:///tmp/memory', 'ftp://host/memory', 'https://user:secret@host/memory'].map(memoryCallback => ({ memoryCallback })),
    ...[null, {}, 'memory', [null], [[]], [{}], Array.from({ length: 101 }, (_, i) => ({ ...memories[0], id: String(i) }))].map(userMemories => ({ userMemories })),
    ...[{ id: 1 }, { id: '' }, { id: 'x\ny' }, { category: null }, { category: '' }, { tier: [] }, { tier: '' },
      { content: 1 }, { content: ' ' }, { content: '中'.repeat(1001) }, { pinned: '1' }].map(fields => ({ userMemories: [{ ...memories[0], ...fields }] })),
    { userMemories: [memories[0], memories[0]] }
  ];
  for (const fields of invalid) assert.throws(() => parseChatRequest({ prompt: 'test', ...fields }), JSON.stringify(fields));
  const stripped = parseChatRequest({ prompt: 'test', userMemories: [{ ...memories[0], userId: 'other' }] });
  assert.equal(Object.hasOwn(stripped.userMemories![0]!, 'userId'), false);
});

test('Memory prompt: stable numeric ID ordering, fixed main-agent prefix and memoryCount survive tool rounds', async t => {
  const fixture = await memoryGateway(t, request => request.messages.length === 2 ? [['plan_step', { title: '核对偏好' }]] : []);
  const body = { memoryEnabled: true, memoryCallback: 'https://control.test/memory', userMemories: memories };
  const events = await fixture.chat(body);
  await fixture.chat({ ...body, userMemories: [...memories].reverse() });
  const prompt = fixture.requests[0]!.messages[0]!.content;
  assert.match(prompt, /【用户个人长期记忆（仅对当前用户生效，回答时自然参考，无需刻意复述除非相关）】\n- \[id=2 \| RULE\] 报告中说明验证范围\n- \[id=10 \| PREFERENCE\] 默认输出中文表头和汇总行\n- \[id=9007199254740993 \| PROJECT\] 负责长期材料规格项目/);
  assert.match(prompt, /记住\/以后都这样\/忘掉\/别再/);
  assert.match(prompt, /历史项目、个人习惯或过往约定/);
  assert.match(prompt, /严禁保存一次性临时任务指令或密码\/密钥\/Token/);
  for (const request of fixture.requests) {
    assert.equal(request.messages[0]!.content, prompt);
    assert.deepEqual(request.tools.filter(tool => memoryTools.includes(tool.function.name)).map(tool => tool.function.name), memoryTools);
    for (const tool of request.tools.filter(tool => memoryTools.includes(tool.function.name))) {
      assert.equal(tool.function.parameters.additionalProperties, false);
      assert.equal(Object.hasOwn(tool.function.parameters.properties, 'userId'), false);
    }
  }
  assert.deepEqual(memories.map(memory => memory.id), ['9007199254740993', '10', '2']);
  const injected = events.find(event => event.event === 'context.injected')!.data;
  assert.equal(injected.memoryCount, 3); assert.match(String(injected.summary), /3 条个人记忆/);
});

test('Memory tools: all four use verified JWT, preserve callback results and emit linked successful mutation events', async t => {
  const calls: { path: string | undefined; jwt: unknown; body: Record<string, unknown> }[] = [];
  const callback = memoryHttpFixture(t, async (req, res) => {
    const body = await readBody(req, 4096) as Record<string, unknown>;
    calls.push({ path: req.url, jwt: req.headers['x-internal-user-token'], body });
    res.setHeader('Content-Type', 'application/json');
    const data = req.url?.endsWith('/search') ? [{ id: 'archived', content: '历史项目' }] :
      req.url?.endsWith('/save') ? { id: '30', content: '默认输出中文', category: 'PREFERENCE', tier: 'CORE' } :
      req.url?.endsWith('/update') ? { id: '10', content: '输出中文表头并保留汇总行', category: 'PREFERENCE', tier: 'CORE' } : { memoryId: '2' };
    res.end(JSON.stringify({ code: 200, data }));
  });
  t.after(() => callback.close());
  const args: [string, unknown][] = [
    ['memory_save', { content: '默认输出中文', category: 'PREFERENCE', tier: 'CORE', keywords: '语言 中文' }],
    ['memory_update', { memoryId: '10', content: '输出中文表头并保留汇总行', category: 'PREFERENCE', tier: 'CORE', keywords: '表格', reason: '用户修正偏好' }],
    ['memory_delete', { memoryId: '2', reason: '用户要求遗忘' }],
    ['memory_search', { query: '历史 项目', category: 'PROJECT', limit: 20 }]
  ];
  const fixture = await memoryGateway(t, request => request.messages.length === 2 ? args : []);
  const events = await fixture.chat({ memoryEnabled: true, memoryCallback: callback.url + '/memory/', userMemories: memories });
  assert.deepEqual(calls.map(call => call.path), ['/memory/save', '/memory/update', '/memory/delete', '/memory/search']);
  assert.deepEqual(calls.map(call => call.body), args.map(([, body]) => body));
  for (const call of calls) { assert.equal(call.jwt, fixture.jwt); assert.equal(Object.hasOwn(call.body, 'userId'), false); }
  const updates = events.filter(event => event.event === 'memory.updated');
  assert.deepEqual(updates.map(event => event.data.action), ['ADD', 'UPDATE', 'DELETE']);
  assert.deepEqual(updates.map(event => event.data.memoryId), ['30', '10', '2']);
  assert.deepEqual(updates.map(event => event.data.content), ['默认输出中文', '输出中文表头并保留汇总行', memories[2]!.content]);
  for (const event of updates) {
    assert.equal(event.data.status, 'SUCCESS');
    assert.equal(event.data.sessionId, 'memory'); assert.equal(event.data.traceId, 'trace-1');
    const tool = events.find(item => item.event === 'tool.completed' && item.data.spanId === event.data.spanId)!;
    assert.equal(tool.data.status, 'SUCCESS');
    assert.equal(event.data.parentSpanId, tool.data.parentSpanId);
    assert.ok(events.some(item => item.event === 'model.step.started' && item.data.spanId === event.data.parentSpanId));
    assert.ok(event.data.category); assert.ok(event.data.tier);
  }
  const results = fixture.requests[1]!.messages.filter(message => message.role === 'tool');
  assert.equal(results.length, 4);
  assert.deepEqual(JSON.parse(results[3]!.content), [{ id: 'archived', content: '历史项目' }]);
});

test('Memory admission: absent/disabled/missing-callback requests hide memory, refuse forced calls and emit no updates', async t => {
  let callbacks = 0;
  const callback = memoryHttpFixture(t, (_req, res) => { callbacks++; res.end('{}'); });
  t.after(() => callback.close());
  const fixture = await memoryGateway(t, request => request.messages.length === 2 ? memoryTools.map(name => [name, { content: 'forced', memoryId: '2', query: 'test' }]) : []);
  for (const fields of [{}, { memoryEnabled: false, memoryCallback: callback.url }, { memoryEnabled: true }, { memoryCallback: callback.url }]) {
    const events = await fixture.chat({ userMemories: memories, ...fields });
    assert.equal(events.some(event => event.event === 'memory.updated'), false);
    assert.equal(events.find(event => event.event === 'context.injected')!.data.memoryCount, 0);
    assert.equal(events.filter(event => event.event === 'tool.completed' && event.data.status === 'FAILED').length, 4);
    const request = fixture.requests.at(-1)!;
    assert.equal(request.tools.some(tool => memoryTools.includes(tool.function.name)), false);
    assert.doesNotMatch(request.messages[0]!.content, /用户个人长期记忆|memory_save|长期材料规格项目/);
    for (const message of request.messages.filter(item => item.role === 'tool')) assert.match(message.content, /not authorized/);
  }
  assert.equal(callbacks, 0);
});

test('Memory callbacks: Java audit snapshots provide actual saved/archived/deleted content; idempotent saves emit no update', async t => {
  let duplicate = false;
  const callback = memoryHttpFixture(t, (req, res) => {
    const data = duplicate ? null : req.url === '/save' ? {
      id: 'audit-1', memoryId: '41', afterContent: '服务端确认的偏好', afterCategory: 'PREFERENCE', afterTier: 'CORE'
    } : req.url === '/update' ? {
      id: 'audit-2', memoryId: '42', afterContent: '归档记忆内容', afterCategory: 'RULE', afterTier: 'ARCHIVAL'
    } : {
      id: 'audit-3', memoryId: '43', beforeContent: '已遗忘的归档项目', beforeCategory: 'PROJECT', beforeTier: 'ARCHIVAL'
    };
    res.end(JSON.stringify({ code: 200, data }));
  });
  const fixture = await memoryGateway(t, payload => payload.messages.length === 2 ? [
    ['memory_save', { content: '用户偏好' }], ['memory_update', { memoryId: '42', tier: 'ARCHIVAL' }], ['memory_delete', { memoryId: '43' }]
  ] : []);
  const events = await fixture.chat({ memoryEnabled: true, memoryCallback: callback.url });
  const updates = events.filter(event => event.event === 'memory.updated');
  assert.deepEqual(updates.map(event => [event.data.memoryId, event.data.content, event.data.category, event.data.tier]), [
    ['41', '服务端确认的偏好', 'PREFERENCE', 'CORE'], ['42', '归档记忆内容', 'RULE', 'ARCHIVAL'], ['43', '已遗忘的归档项目', 'PROJECT', 'ARCHIVAL']
  ]);
  duplicate = true;
  const noChange = await fixture.chat({ memoryEnabled: true, memoryCallback: callback.url });
  assert.equal(noChange.some(event => event.event === 'memory.updated'), false);
  assert.ok(noChange.filter(event => event.event === 'tool.completed').every(event => event.data.status === 'SUCCESS'));
  assert.ok(fixture.requests.at(-1)!.messages.filter(message => message.role === 'tool').every(message => JSON.parse(message.content).changed === false));
});

test('Memory admission: an enabled main agent with no core memories still gets all four tools', async t => {
  const fixture = await memoryGateway(t, () => []);
  const events = await fixture.chat({ memoryEnabled: true, memoryCallback: 'https://control.test/memory' });
  assert.equal(events.find(event => event.event === 'context.injected')!.data.memoryCount, 0);
  assert.doesNotMatch(String(events.find(event => event.event === 'context.injected')!.data.summary), /条个人记忆/);
  assert.match(fixture.requests[0]!.messages[0]!.content, /个人记忆使用准则/);
  assert.deepEqual(fixture.requests[0]!.tools.filter(tool => memoryTools.includes(tool.function.name)).map(tool => tool.function.name), memoryTools);
});

test('Memory boundary: CONFIG children never receive memory fields, schema or prompt, even with explicit memory allow-list', async t => {
  const spy = t.mock.method(EmbeddedOrchestratorDriver.prototype, 'run');
  const fixture = await memoryGateway(t, request => {
    if (request.messages.length !== 2) return [];
    return request.model === 'parent' ? [['subagent_delegate', { agentCode: 'child', prompt: '独立核对任务' }]] : [['memory_save', { content: '子 Agent 不可写入' }]];
  });
  const events = await fixture.chat({ memoryEnabled: true, memoryCallback: 'https://control.test/memory', userMemories: memories,
    authorizedSubagents: [{ agentCode: 'child', type: 'CONFIG', model: 'child', shareSandbox: true, allowedTools: memoryTools }] });
  const child = spy.mock.calls.map(call => call.arguments[0] as RunContext).find(context => context.depth === 1)!;
  assert.ok(child);
  for (const field of ['userMemories', 'memoryCallback', 'memoryEnabled']) assert.equal(Object.hasOwn(child.request, field), false);
  const childRequests = fixture.requests.filter(request => request.model === 'child');
  assert.equal(childRequests.length, 2);
  for (const request of childRequests) {
    assert.equal(request.tools.some(tool => memoryTools.includes(tool.function.name)), false);
    assert.doesNotMatch(request.messages[0]!.content, /用户个人长期记忆|memory_save|长期材料规格项目/);
  }
  assert.equal(events.find(event => event.event === 'context.injected' && event.data.agentCode === 'child')!.data.memoryCount, 0);
  assert.equal(events.some(event => event.event === 'memory.updated'), false);
  assert.match(childRequests[1]!.messages.find(message => message.role === 'tool')!.content, /not authorized/);
  // Defense in depth: even a caller that manually supplies parent fields at depth 1 gets no memory capability.
  const defensiveEvents: { event: string; data: Record<string, unknown> }[] = [];
  await fixture.driver.run({ ...child, request: { ...child.request, memoryEnabled: true, memoryCallback: 'https://control.test/memory', userMemories: memories },
    emit: (event, data) => defensiveEvents.push({ event, data }) });
  assert.equal(defensiveEvents.find(event => event.event === 'context.injected')!.data.memoryCount, 0);
  assert.equal(defensiveEvents.some(event => event.event === 'memory.updated'), false);
});

test('Memory tools: invalid fields and forged user identity are rejected before any callback', async t => {
  let callbacks = 0;
  const callback = memoryHttpFixture(t, (_req, res) => { callbacks++; res.end('{}'); });
  t.after(() => callback.close());
  const attempts: [string, unknown][] = [
    ['memory_save', { content: '偏好', userId: 'other' }], ['memory_save', { content: '偏好', sourceType: 'MANUAL' }],
    ['memory_save', { content: '' }], ['memory_save', { content: 'x'.repeat(501) }], ['memory_save', { content: 1 }],
    ['memory_save', { content: '偏好', category: 'INVALID' }], ['memory_save', { content: '偏好', tier: 'INVALID' }],
    ['memory_update', { memoryId: '10', reason: '缺少更新字段' }], ['memory_update', { content: '缺少ID' }],
    ['memory_delete', { memoryId: '' }], ['memory_delete', { memoryId: 2 }],
    ['memory_search', { query: 'test', limit: 21 }], ['memory_search', { query: 'test', limit: 0 }],
    ['memory_search', { query: 'test', limit: 1.5 }], ['memory_search', { query: 'test', limit: '2' }]
  ];
  const fixture = await memoryGateway(t, request => request.messages.length === 2 ? attempts : []);
  const events = await fixture.chat({ memoryEnabled: true, memoryCallback: callback.url });
  assert.equal(callbacks, 0);
  assert.equal(events.filter(event => event.event === 'tool.completed' && event.data.status === 'FAILED').length, attempts.length);
  assert.equal(events.some(event => event.event === 'memory.updated'), false);
});

test('Memory boundary: EXTERNAL delegates receive only their prompt and session metadata, never personal memory fields', async t => {
  let delegated: Record<string, unknown> | undefined;
  const remote = memoryHttpFixture(t, async (req, res) => {
    delegated = await readBody(req, 4096) as Record<string, unknown>;
    res.end(JSON.stringify({ content: '外部任务完成' }));
  });
  const fixture = await memoryGateway(t, payload => payload.messages.length === 2 ? [['subagent_delegate', { agentCode: 'external', prompt: '只核对委派内容' }]] : []);
  const events = await fixture.chat({ memoryEnabled: true, memoryCallback: 'https://control.test/memory', userMemories: memories,
    authorizedSubagents: [{ agentCode: 'external', type: 'EXTERNAL', protocol: 'HTTP_SSE', endpoint: remote.url }] });
  assert.deepEqual(delegated, { prompt: '只核对委派内容', sessionId: 'memory', traceId: 'trace-1' });
  assert.equal(events.some(event => event.event === 'memory.updated'), false);
});

test('Memory callbacks: HTTP/business/JSON/redirect/identity failures never report successful memory changes', async t => {
  let redirects = 0;
  const callback = memoryHttpFixture(t, (req, res) => {
    if (req.url?.startsWith('/http/')) { res.writeHead(500).end(); return; }
    if (req.url?.startsWith('/business/')) { res.end(JSON.stringify({ code: 403, msg: 'Denied' })); return; }
    if (req.url?.startsWith('/false/')) { res.end(JSON.stringify({ code: 200, data: false })); return; }
    if (req.url?.startsWith('/invalid/')) { res.end('invalid memory-model-key'); return; }
    if (req.url?.startsWith('/redirect/')) { res.writeHead(307, { Location: '/redirected' }).end(); return; }
    if (req.url === '/redirected') { redirects++; res.end('{}'); return; }
    res.end(JSON.stringify({ code: 200, data: { id: 'someone-else' } }));
  });
  t.after(() => callback.close());
  const fixture = await memoryGateway(t, request => request.messages.length === 2 ? [['memory_update', { memoryId: '10', content: '更新偏好' }]] : []);
  for (const path of ['http', 'business', 'false', 'invalid', 'redirect', 'mismatch']) {
    const events = await fixture.chat({ memoryEnabled: true, memoryCallback: callback.url + '/' + path });
    assert.equal(events.some(event => event.event === 'memory.updated'), false, path);
    assert.equal(events.find(event => event.event === 'tool.completed')!.data.status, 'FAILED', path);
    assert.doesNotMatch(JSON.stringify(events), /memory-model-key/);
  }
  assert.equal(redirects, 0);
});
