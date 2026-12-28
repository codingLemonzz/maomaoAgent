import test, { type TestContext } from 'node:test';
import assert from 'node:assert/strict';
import { createGateway, parseMemoryExtractRequest, readBody } from '../src/server.js';
import { MemoryExtractor, parseMemoryExtractOperations } from '../src/memory/MemoryExtractor.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import type { HarnessRuntimeDriver } from '../src/harness/HarnessRuntimeDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import type { MemoryExtractRequest, UserMemory } from '../src/types.js';
import { issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';
import { memoryHttpFixture } from './memoryTestTransport.js';

const existingMemories: UserMemory[] = [
  { id: '1', content: '习惯英文回复', category: 'PREFERENCE', tier: 'CORE' },
  { id: '2', content: '不再负责的历史项目', category: 'PROJECT', tier: 'ARCHIVAL' }
];
const request: MemoryExtractRequest = { mainAgent: {}, userPrompt: '以后改用中文回复，并忘掉历史项目', assistantReply: '已确认', existingMemories };
const decisions = [
  { action: 'ADD', content: '负责材料规格长期项目', category: 'PROJECT', tier: 'CORE', keywords: '材料 规格', confidence: 0.9, reason: '用户明确说明' },
  { action: 'UPDATE', memoryId: '1', content: '习惯中文回复', category: 'PREFERENCE', tier: 'CORE', confidence: 0.95 },
  { action: 'DELETE', memoryId: '2', confidence: 1, reason: '用户要求遗忘' }
];

async function extractionGateway(t: TestContext, driver: HarnessRuntimeDriver) {
  const temp = await temporaryDirectory();
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxMode: 'local',
    sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }), driver });
  t.after(async () => { await gateway.close(); await temp.cleanup(); });
  const server = memoryHttpFixture(t, gateway.server.listeners('request')[0] as Parameters<typeof memoryHttpFixture>[1]);
  return { gateway, baseUrl: server.url,
    headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': token('extract') } };
}

test('Memory extraction parser: accepts ADD/UPDATE/DELETE/NOOP and fenced JSON while preserving allowed fields only', () => {
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: decisions }), existingMemories), decisions);
  assert.deepEqual(parseMemoryExtractOperations('```json\n' + JSON.stringify({ operations: decisions }) + '\n```', existingMemories), decisions);
  assert.deepEqual(parseMemoryExtractOperations('```\n{"operations":[{"action":"NOOP","memoryId":"1"}]}\n```', existingMemories), [{ action: 'NOOP', memoryId: '1' }]);
  assert.deepEqual(parseMemoryExtractOperations('{"operations":[{"action":"NOOP"}]}', existingMemories), [{ action: 'NOOP' }]);
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [{ ...decisions[0], userId: 'forged', sourceType: 'MANUAL', other: true }] }), existingMemories), [decisions[0]]);
});

test('Memory extraction parser: malformed JSON, wrong envelopes, unknown IDs and invalid operations safely yield no writes', () => {
  for (const raw of ['', 'not JSON', '```json\n{broken}\n```', 'null', '[]', '{}', '{"operations":null}', '{"operations":{}}', '{"operations":[null,[],1,{}]}']) {
    assert.deepEqual(parseMemoryExtractOperations(raw, existingMemories), [], raw);
  }
  const invalid = [
    { ...decisions[0], action: 'ROLLBACK' }, { ...decisions[0], content: '' }, { ...decisions[0], content: 10 },
    { ...decisions[0], content: 'x'.repeat(501) }, { ...decisions[0], category: 'INVALID' }, { ...decisions[0], tier: 'INVALID' },
    { ...decisions[0], keywords: [] }, { ...decisions[0], keywords: 'x'.repeat(513) }, { ...decisions[0], reason: false },
    { ...decisions[0], reason: 'x'.repeat(501) }, { ...decisions[0], confidence: 0.7499 }, { ...decisions[0], confidence: 1.1 },
    { ...decisions[0], confidence: '0.9' }, { ...decisions[0], confidence: undefined },
    { ...decisions[1], memoryId: undefined }, { ...decisions[1], memoryId: 'foreign-id' }, { ...decisions[1], memoryId: 1 },
    { ...decisions[2], memoryId: undefined }, { ...decisions[2], memoryId: 'foreign-id' }
  ];
  for (const operation of invalid) assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [operation] }), existingMemories), [], JSON.stringify(operation));
});

test('Memory extraction conflict handling: existing content becomes NOOP; targeted additions become UPDATE; duplicate/conflicting writes are bounded', () => {
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [{ ...decisions[0], content: ' 习惯英文回复 ' }] }), existingMemories), [{ action: 'NOOP', memoryId: '1' }]);
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [{ ...decisions[1], content: existingMemories[0]!.content }] }), existingMemories), [{ action: 'NOOP', memoryId: '1' }]);
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [{ ...decisions[0], memoryId: '1', content: '改用中文回复' }] }), existingMemories), [{ ...decisions[0], action: 'UPDATE', memoryId: '1', content: '改用中文回复' }]);
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [{ ...decisions[1], content: existingMemories[1]!.content }] }), existingMemories), []);
  const output = parseMemoryExtractOperations(JSON.stringify({ operations: [
    decisions[1], { action: 'DELETE', memoryId: '1', confidence: 1 }, decisions[0], decisions[0], decisions[2],
    { ...decisions[0], content: '第四个新记忆' }
  ] }), existingMemories);
  assert.deepEqual(output, [decisions[1], decisions[0], decisions[2]]);
  assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [{ ...decisions[0], confidence: 0.75 }] }), []), [{ ...decisions[0], confidence: 0.75 }]);
});

test('Memory extraction parser: sensitive credentials and identifiers are discarded in content, keywords and reason', () => {
  const sensitive = ['sk-secret-key', 'Bearer private-token', 'ghp_private', 'AKIA123456789', 'X-Amz-Signature=secret',
    '-----BEGIN RSA PRIVATE KEY-----', 'password=secret', 'passwd:secret', 'secret=private', '密码是保密值',
    '110101199001011234', '6222021234567890123'];
  for (const value of sensitive) for (const field of ['content', 'keywords', 'reason']) {
    const operation = { ...decisions[0], [field]: value };
    assert.deepEqual(parseMemoryExtractOperations(JSON.stringify({ operations: [operation] }), existingMemories), [], `${field}: ${value}`);
  }
});

test('Memory extractor: Qwen JSON request, low temperature, thinking disabled, bounded inputs and authoritative model configuration', async t => {
  let seen: Record<string, unknown> | undefined;
  const remote = memoryHttpFixture(t, async (req, res) => {
    assert.equal(req.url, '/enterprise/chat/completions'); assert.equal(req.headers.authorization, 'Bearer extraction-key');
    seen = await readBody(req, 1024 * 1024) as Record<string, unknown>;
    res.end(JSON.stringify({ choices: [{ message: { content: '```json\n' + JSON.stringify({ operations: decisions }) + '\n```' }, finish_reason: 'stop' }] }));
  });
  t.after(() => remote.close());
  const extractor = new MemoryExtractor({ apiKey: 'fallback-key', baseUrl: remote.url + '/wrong', model: 'wrong-model' });
  const result = await extractor.extract({ ...request, userPrompt: '中'.repeat(20_000), assistantReply: '答'.repeat(20_000),
    existingMemories: [...existingMemories, ...Array.from({ length: 70 }, (_, i) => ({ id: String(i + 3), category: 'FACT', tier: 'CORE', content: '事'.repeat(1200) }))],
    mainAgent: { baseUrl: remote.url + '/enterprise', apiKey: ' extraction-key ', model: 'deepseek-chat' } }, new AbortController().signal);
  assert.deepEqual(result, { operations: decisions });
  assert.ok(seen); assert.equal(seen.model, 'deepseek-chat'); assert.equal(seen.temperature, 0.1);
  assert.equal(seen.enable_thinking, false); assert.equal(seen.stream, false); assert.equal(seen.tools, undefined);
  assert.equal(seen.max_tokens, 2048);
  const messages = seen.messages as { role: string; content: string }[];
  assert.deepEqual(messages.map(message => message.role), ['system', 'user']);
  assert.match(messages[0]!.content, /跨会话长期有效/); assert.match(messages[0]!.content, /一次性临时任务/);
  assert.match(messages[0]!.content, /助手的建议或推测不能当成用户事实/);
  assert.match(messages[0]!.content, /冲突时必须 UPDATE/); assert.match(messages[0]!.content, /NOOP/);
  assert.match(messages[0]!.content, /密码、密钥、Token/);
  const input = JSON.parse(messages[1]!.content);
  assert.equal(input.userPrompt.length, 8000); assert.equal(input.assistantReply.length, 8000);
  assert.equal(input.existingMemories.length, 60); assert.equal(input.existingMemories[2].content.length, 1000);
});

test('Memory extractor: unsupported enable_thinking retries once without it and keeps temperature, model and abort signal', async t => {
  const bodies: Record<string, unknown>[] = [];
  const remote = memoryHttpFixture(t, async (req, res) => {
    bodies.push(await readBody(req, 8192) as Record<string, unknown>);
    if (bodies.length === 1) { res.writeHead(422).end('Unsupported enable_thinking'); return; }
    res.end(JSON.stringify({ choices: [{ message: { content: '{"operations":[{"action":"NOOP","memoryId":"1"}]}' } }] }));
  });
  t.after(() => remote.close());
  const result = await new MemoryExtractor({ baseUrl: remote.url, apiKey: 'retry-key', model: 'deepseek-chat' }).extract(request, new AbortController().signal);
  assert.deepEqual(result, { operations: [{ action: 'NOOP', memoryId: '1' }] });
  assert.equal(bodies.length, 2); assert.equal(bodies[0]!.enable_thinking, false);
  assert.deepEqual(bodies[0], { ...bodies[1], enable_thinking: false });
});

test('Memory extractor: malformed/model-error/incomplete/credential responses, transport failures and cancellation return empty operations', async t => {
  const payloads = [
    'not JSON extraction-key', JSON.stringify({ choices: [{ message: { content: '{invalid}' } }] }),
    JSON.stringify({ choices: [{ message: { content: '{}' } }] }), JSON.stringify({ error: { message: 'private' } }),
    JSON.stringify({ choices: [{ message: { content: JSON.stringify({ operations: decisions }) }, finish_reason: 'length' }] }),
    JSON.stringify({ choices: [{ message: { content: JSON.stringify({ operations: decisions }), tool_calls: [{}] } }] }),
    JSON.stringify({ choices: [{ message: { content: '{"operations":[{"action":"ADD","content":"extraction-key","confidence":1}]}' } }] })
  ];
  let index = 0;
  let hits = 0;
  const remote = memoryHttpFixture(t, (_req, res) => { hits++; if (index === payloads.length) res.writeHead(503).end(); else res.end(payloads[index]); });
  t.after(() => remote.close());
  const extractor = new MemoryExtractor({ baseUrl: remote.url, apiKey: 'extraction-key' });
  for (index = 0; index <= payloads.length; index++) assert.deepEqual(await extractor.extract(request, new AbortController().signal), { operations: [] });
  const count = hits;
  const controller = new AbortController(); controller.abort();
  assert.deepEqual(await extractor.extract(request, controller.signal), { operations: [] }); assert.equal(hits, count);
  assert.deepEqual(await new MemoryExtractor({ baseUrl: 'file:///tmp/model', apiKey: 'key' }).extract(request, new AbortController().signal), { operations: [] });
  assert.deepEqual(await new MemoryExtractor({ baseUrl: remote.url, apiKey: 'bad\r\nkey' }).extract(request, new AbortController().signal), { operations: [] });
});

test('Memory extract request: validates both texts, mainAgent and the 60-item deduplication context', () => {
  assert.deepEqual(parseMemoryExtractRequest(request), request);
  assert.deepEqual(parseMemoryExtractRequest({ userPrompt: 'test', assistantReply: 'done' }).existingMemories, []);
  for (const fields of [null, [], {}, { ...request, userPrompt: '' }, { ...request, assistantReply: 1 },
    { ...request, userPrompt: 'x'.repeat(500_001) }, { ...request, mainAgent: [] }, { ...request, mainAgent: { baseUrl: 'file:///tmp' } },
    { ...request, existingMemories: null }, { ...request, existingMemories: Array.from({ length: 61 }, (_, i) => ({ ...existingMemories[0], id: String(i) })) }]) {
    assert.throws(() => parseMemoryExtractRequest(fields));
  }
});

test('Memory extraction endpoint: deterministic mock ADD/UPDATE/DELETE/NOOP, both routes and strict JWT/session/owner boundaries', async t => {
  const fixture = await extractionGateway(t, new EmbeddedOrchestratorDriver({ mode: 'mock' }));
  const body = { mainAgent: {}, userPrompt: '记住：输出中文表头', assistantReply: '好的', existingMemories: [] };
  const post = (path: string, payload: unknown, headers: Record<string, string> = fixture.headers) => fetch(fixture.baseUrl + path, { method: 'POST', headers, body: JSON.stringify(payload) });
  const path = '/v1/sessions/extract/extract-memory';
  const first = await post(path, body); assert.equal(first.status, 200);
  const expected = { operations: [{ action: 'ADD', content: '输出中文表头', category: 'PREFERENCE', tier: 'CORE', confidence: 0.9 }] };
  assert.deepEqual(await first.json(), expected);
  assert.deepEqual(await (await post(path, body)).json(), expected);
  const known = [{ id: '9', content: '输出中文表头', category: 'PREFERENCE', tier: 'CORE' }];
  assert.deepEqual(await (await post(path, { ...body, existingMemories: known })).json(), { operations: [{ action: 'NOOP', memoryId: '9' }] });
  const updated = await (await post(path, { ...body, userPrompt: '记住：改为英文表头', existingMemories: known })).json();
  assert.equal(updated.operations[0].action, 'UPDATE'); assert.equal(updated.operations[0].memoryId, '9');
  const deleted = await (await post(path, { ...body, userPrompt: '忘掉：输出中文表头', existingMemories: known })).json();
  assert.equal(deleted.operations[0].action, 'DELETE'); assert.equal(deleted.operations[0].memoryId, '9');
  assert.deepEqual(await (await post('/internal' + path, { ...body, userPrompt: '查今天天气' })).json(), { operations: [] });
  assert.equal((await post(path, body, { 'Content-Type': 'application/json' })).status, 401);
  assert.equal((await post(path, body, { ...fixture.headers, 'X-Internal-User-Token': 'invalid' })).status, 401);
  assert.equal((await post(path, body, { ...fixture.headers, 'X-Internal-User-Token': token('different') })).status, 403);
  assert.equal((await post(path, { ...body, userId: '101' }, { ...fixture.headers, 'X-Internal-User-Token': token('extract', { userId: 'other' }) })).status, 403);
  assert.equal((await post(path, body, { ...fixture.headers, 'Content-Type': 'text/plain' })).status, 415);
  assert.equal((await post(path, { ...body, assistantReply: '' })).status, 400);
  assert.equal((await fetch(fixture.baseUrl + path, { headers: fixture.headers })).status, 405);
});

test('Memory extraction endpoint: embedded model operations and malformed JSON degradation use the actual HTTP path', async t => {
  let invalid = false;
  let hits = 0;
  const remote = memoryHttpFixture(t, async (req, res) => {
    hits++; const payload = await readBody(req, 8192) as { enable_thinking: boolean; model: string };
    assert.equal(payload.enable_thinking, false); assert.equal(payload.model, 'deepseek-chat');
    res.end(JSON.stringify({ choices: [{ message: { content: invalid ? 'invalid-json' : JSON.stringify({ operations: decisions }) }, finish_reason: 'stop' }] }));
  });
  t.after(() => remote.close());
  const fixture = await extractionGateway(t, new EmbeddedOrchestratorDriver());
  const post = () => fetch(fixture.baseUrl + '/v1/sessions/extract/extract-memory', { method: 'POST', headers: fixture.headers,
    body: JSON.stringify({ ...request, mainAgent: { baseUrl: remote.url, apiKey: 'endpoint-key', model: 'deepseek-chat' } }) });
  const response = await post(); assert.equal(response.status, 200); assert.deepEqual(await response.json(), { operations: decisions });
  invalid = true;
  const fallback = await post(); assert.equal(fallback.status, 200); assert.deepEqual(await fallback.json(), { operations: [] });
  assert.equal(hits, 2);
});

test('Memory extraction lifecycle: pending extraction neither blocks chat completion nor allocates a chat controller; shutdown cancels it', async t => {
  let started!: () => void;
  const waiting = new Promise<void>(resolve => { started = resolve; });
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  const remote = memoryHttpFixture(t, async (_req, res) => {
    started(); await pending;
    res.end(JSON.stringify({ choices: [{ message: { content: '{"operations":[]}' } }] }));
  });
  t.after(() => remote.close());
  const fixture = await extractionGateway(t, { mode: 'embedded', async run() { return { text: '正常主响应', promptTokens: 0, completionTokens: 0 }; } });
  const extraction = fetch(fixture.baseUrl + '/v1/sessions/extract/extract-memory', { method: 'POST', headers: fixture.headers,
    body: JSON.stringify({ ...request, mainAgent: { baseUrl: remote.url, apiKey: 'lifecycle-key' } }) });
  await waiting;
  try {
    const chat = await fetch(fixture.baseUrl + '/internal/v1/sessions/extract/chat', { method: 'POST', headers: fixture.headers, body: JSON.stringify({ prompt: '正常对话' }) });
    assert.equal(chat.status, 200); assert.match(await chat.text(), /session.completed/);
  } finally { release(); }
  assert.deepEqual(await (await extraction).json(), { operations: [] });
  // A second in-flight extraction must be aborted and drained on gateway shutdown.
  const remotePending = memoryHttpFixture(t, (_req, _res) => { started(); });
  t.after(() => remotePending.close());
  const shutdownStarted = new Promise<void>(resolve => { started = resolve; });
  const cancelled = fetch(fixture.baseUrl + '/v1/sessions/extract/extract-memory', { method: 'POST', headers: fixture.headers,
    body: JSON.stringify({ ...request, mainAgent: { baseUrl: remotePending.url, apiKey: 'lifecycle-key' } }) }).catch(() => undefined);
  await shutdownStarted;
  await fixture.gateway.close();
  await cancelled;
});
