import test, { type TestContext } from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createGateway, parseChatRequest, readBody } from '../src/server.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { redactSignedUrls, sseMessages } from '../src/transport.js';
import type { ChatRequest } from '../src/types.js';
import { httpFixture, issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';

interface ModelRequest {
  model: string;
  tools: { function: { name: string; parameters: { required: string[] } } }[];
  messages: { role: string; content: string; tool_call_id?: string }[];
}

async function chatFixture(t: TestContext, reply: (request: ModelRequest) => [string, unknown][]) {
  const temp = await temporaryDirectory();
  const requests: ModelRequest[] = [];
  const model = await httpFixture(async (req, res) => {
    if (req.url !== '/enterprise/chat/completions' || req.headers.authorization !== 'Bearer enterprise-key') { res.writeHead(401).end(); return; }
    const request = await readBody(req, 1024 * 1024) as ModelRequest;
    requests.push(request);
    const calls = reply(request);
    const delta = calls.length ? { tool_calls: calls.map(([name, args], index) => ({ index, id: `call-${requests.length}-${index}`,
      function: { name, arguments: JSON.stringify(args) } })) } : { content: '完成' };
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.end(`data: ${JSON.stringify({ choices: [{ delta, finish_reason: calls.length ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
  });
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, sandboxMode: 'local',
    sandboxProvider: new LocalIsolatedSandboxProvider({ root: temp.root }),
    driver: new EmbeddedOrchestratorDriver({ apiKey: 'fallback-key', baseUrl: model.url + '/fallback', maxSteps: 5 }) });
  t.after(async () => { await gateway.close(); await model.close(); await temp.cleanup(); });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  const jwt = token('sign');
  return { requests, jwt, async chat(body: Partial<ChatRequest>) {
    const response = await fetch(`http://127.0.0.1:${address.port}/internal/v1/sessions/sign/chat`, {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Internal-User-Token': jwt },
      body: JSON.stringify({ prompt: '分析附件', ...body,
        mainAgent: { model: 'parent', baseUrl: model.url + '/enterprise', apiKey: 'enterprise-key', ...body.mainAgent } })
    });
    assert.equal(response.status, 200);
    const events: { event: string; data: Record<string, unknown> }[] = [];
    for await (const message of sseMessages(response)) events.push({ event: message.event, data: JSON.parse(message.data) });
    assert.equal(events.at(-1)?.event, 'session.completed', String(events.at(-1)?.data.message));
    return events;
  } };
}

test('Presign input: validates callback and keeps only named MCP signatures and supported fields', () => {
  for (const filePresignCallback of [null, false, '', 'file:///tmp/sign', 'https://user:secret@host/sign']) {
    assert.throws(() => parseChatRequest({ prompt: 'test', filePresignCallback }), { status: 400 });
  }
  const inputSchema = { properties: { url: { type: 'string' } }, required: ['url'] };
  const request = parseChatRequest({ prompt: 'test', authorizedMcpServers: [{ mcpCode: 'erp', endpoint: 'https://mcp.test',
    tools: [null, [], 0, {}, { name: ' ' }, { name: ' parse ', description: 'Read', inputSchema, extra: 'ignored' },
      { name: 'ping', description: 42, inputSchema: [] }] }] });
  assert.deepEqual(request.authorizedMcpServers[0]?.tools, [{ name: 'parse', description: 'Read', inputSchema }, { name: 'ping' }]);
  for (const settings of [{ baseUrl: 'file:///tmp' }, { apiKey: 1 }, { modelProvider: [] }, { contextWindow: 1.5 }]) {
    assert.throws(() => parseChatRequest({ prompt: 'test', authorizedSubagents: [{ agentCode: 'child', type: 'CONFIG', ...settings }] }), { status: 400 });
  }
});

test('Presign admission: missing MCP, callback or input files hides the tool and blocks forced calls', async t => {
  let posts = 0;
  const remote = await httpFixture((req, res) => { if (req.method === 'POST') posts++; res.end('data'); });
  t.after(() => remote.close());
  const fixture = await chatFixture(t, request => request.messages.length === 2 ? [['file_presign', { fileId: '1' }]] : []);
  const inputFiles = [{ fileId: '1', fileName: 'a.csv', downloadUrl: remote.url + '/download' }];
  const filePresignCallback = remote.url + '/sign';
  const authorizedMcpServers = [{ mcpCode: 'files', endpoint: remote.url + '/mcp' }];
  for (const body of [{ inputFiles, filePresignCallback }, { inputFiles, authorizedMcpServers }, { authorizedMcpServers, filePresignCallback }]) {
    const events = await fixture.chat(body);
    assert.equal(events.find(item => item.event === 'tool.completed')?.data.status, 'FAILED');
    assert.match(fixture.requests.at(-1)!.messages.at(-1)!.content, /not authorized/);
  }
  assert.equal(posts, 0);
  assert.equal(fixture.requests.length, 6);
  for (const request of fixture.requests) {
    assert.ok(!request.tools.some(tool => tool.function.name === 'file_presign'));
    assert.doesNotMatch(request.messages[0]!.content, /file_presign/);
  }
});

test('Presign scope: unknown, conflicting, ambiguous, empty and ID-less selectors never reach the callback', async t => {
  let posts = 0;
  const remote = await httpFixture((req, res) => { if (req.method === 'POST') posts++; res.end('data'); });
  t.after(() => remote.close());
  const attempts = [{ fileId: 'other' }, { fileId: 'other', fileName: 'a.csv' }, { fileName: 'a.csv' }, {}, { fileName: '  ' },
    { fileId: 1 }, { fileName: 'missing-id' }, { fileId: '1', fileName: '/workspace/uploads/second' }];
  const fixture = await chatFixture(t, request => request.messages.length === 2 ? attempts.map(args => ['file_presign', args]) : []);
  const events = await fixture.chat({ filePresignCallback: remote.url + '/sign', authorizedMcpServers: [{ mcpCode: 'files', endpoint: remote.url }],
    inputFiles: [{ fileId: '1', fileName: 'a.csv', downloadUrl: remote.url },
      { fileId: '2', fileName: 'a.csv', targetPath: '/workspace/uploads/second', downloadUrl: remote.url },
      { fileName: 'missing-id', downloadUrl: remote.url }] });
  assert.equal(posts, 0);
  assert.equal(events.filter(e => e.event === 'tool.completed' && e.data.status === 'FAILED').length, attempts.length);
  assert.equal(fixture.requests.at(-1)!.messages.filter(m => m.role === 'tool' && JSON.parse(m.content).error).length, attempts.length);
});

test('Presign chain: parent cannot use child-only MCP or presign, while shared CONFIG signs, calls MCP and reports redacted progress', async t => {
  const signedUrl = 'https://storage.test/private/a.csv?opaque=' + 'x'.repeat(600) + '&X-Amz-Signature=private-signature';
  let downloads = 0;
  const callbacks: { path?: string; jwt?: string | string[]; type?: string; body: unknown }[] = [];
  const mcpCalls: unknown[] = [];
  const remote = await httpFixture(async (req, res) => {
    if (req.url === '/internal-download') { downloads++; res.end('a,b'); return; }
    if (req.method === 'POST' && req.url?.startsWith('/sign/')) {
      callbacks.push({ path: req.url, jwt: req.headers['x-internal-user-token'], type: req.headers['content-type'], body: await readBody(req, 1000) });
      res.end(JSON.stringify({ code: 200, data: { url: signedUrl, fileName: 'not-trusted', expiresInSeconds: 240 } })); return;
    }
    if (req.url !== '/mcp') { res.writeHead(404).end(); return; }
    const rpc = await readBody(req, 8192) as { id?: string; method: string; params: unknown };
    if (rpc.method === 'notifications/initialized') { res.writeHead(202).end(); return; }
    if (rpc.method === 'tools/call') mcpCalls.push(rpc.params);
    const params = rpc.params as { name?: string };
    res.end(JSON.stringify({ jsonrpc: '2.0', id: rpc.id, result: rpc.method === 'initialize' ? { capabilities: {} } :
      params.name === 'get_translation_status' ? { content: [{ type: 'text', text: JSON.stringify({ data: {
        status: 'running', stage: '渲染 PDF 图片', progress: 40, task_id: '56ca4ecc-1234', message: signedUrl
      } }) }] } : { echoed: signedUrl } }));
  });
  t.after(() => remote.close());
  const run = t.mock.method(EmbeddedOrchestratorDriver.prototype, 'run');
  const fixture = await chatFixture(t, request => {
    if (request.model === 'parent') {
      if (request.messages.length === 2) return [['mcp_call', { mcpCode: 'doc-parser', toolName: 'parse', arguments: {} }],
        ['file_presign', { fileId: 'folder/1' }]];
      return request.messages.length === 5 ? [['subagent_delegate', { agentCode: 'reader', prompt: '解析文件' }]] : [];
    }
    if (request.messages.length === 2) return [['file_presign', { fileId: 'folder/1' }]];
    if (request.messages.length === 4) {
      const { url } = JSON.parse(request.messages.at(-1)!.content);
      return [['mcp_call', { mcpCode: 'doc-parser', toolName: 'parse', arguments: { file_url: url } }]];
    }
    if (request.messages.length === 6) return [['mcp_call', { mcpCode: 'doc-parser', toolName: 'get_translation_status', arguments: { task_id: '56ca4ecc-1234' } }]];
    return [];
  });
  const tools = Array.from({ length: 100 }, (_, i) => ({ name: i ? 'extra-' + i : 'parse', description: '长'.repeat(150),
    inputSchema: { properties: { file_url: { type: 'string', description: 'schema-private' }, format: {} }, required: ['file_url'] } }));
  const events = await fixture.chat({ mainAgent: { mcpCodes: [] }, executionMode: 'READ_ONLY', filePresignCallback: remote.url + '/sign/',
    inputFiles: [{ fileId: 'folder/1', fileName: 'a.csv', downloadUrl: remote.url + '/internal-download' }],
    authorizedMcpServers: [{ mcpCode: 'doc-parser', endpoint: remote.url + '/mcp', tools }, { mcpCode: 'unbound', endpoint: remote.url + '/hidden' }],
    authorizedSubagents: [{ agentCode: 'reader', type: 'CONFIG', shareSandbox: true, model: 'child', mcpCodes: ['doc-parser'] }] });
  assert.equal(downloads, 1);
  assert.deepEqual(callbacks, [{ path: '/sign/folder%2F1', jwt: fixture.jwt, type: 'application/json', body: { ttlSeconds: 300 } }]);
  assert.deepEqual(mcpCalls, [{ name: 'parse', arguments: { file_url: signedUrl } }, { name: 'get_translation_status', arguments: { task_id: '56ca4ecc-1234' } }]);
  const parent = fixture.requests.filter(r => r.model === 'parent');
  assert.equal(parent.length, 3);
  for (const request of parent) {
    assert.ok(!request.tools.some(tool => tool.function.name === 'file_presign'));
    assert.match(request.messages[0]!.content, /授权 MCP：\[\]/);
    assert.doesNotMatch(request.messages[0]!.content, /doc-parser|file_presign/);
  }
  assert.deepEqual(parent[1]!.messages.filter(message => message.role === 'tool').map(message => JSON.parse(message.content)),
    [{ error: 'MCP server is not authorized: doc-parser' }, { error: 'Tool is not authorized: file_presign' }]);
  const parentContext = run.mock.calls.find(call => !call.arguments[0].depth)!.arguments[0];
  assert.deepEqual(parentContext.request.authorizedMcpServers.map(server => server.mcpCode), ['doc-parser', 'unbound']);
  const childContext = run.mock.calls.find(call => call.arguments[0].depth === 1)!.arguments[0];
  assert.deepEqual(childContext.request.mainAgent.mcpCodes, ['doc-parser']);
  assert.deepEqual(childContext.request.authorizedMcpServers.map(server => server.mcpCode), ['doc-parser']);
  const injected = events.filter(event => event.event === 'context.injected');
  assert.deepEqual(injected.map(event => event.data.mcpCount), [0, 1]);
  assert.match(String(injected[0]!.data.summary), /0 个 MCP 服务/);
  const child = fixture.requests.filter(r => r.model === 'child'); assert.equal(child.length, 4);
  assert.deepEqual(child[0]!.tools.find(tool => tool.function.name === 'file_presign')?.function.parameters.required, []);
  const system = child[0]!.messages[0]!.content;
  assert.match(system, /仅在远程 MCP 需要 HTTP 下载链接时按需调用 file_presign/);
  assert.doesNotMatch(system, /unbound|internal-download|schema-private|enterprise-key|\/sign\//);
  const catalog = system.split('授权 MCP：')[1]!.split('\n')[0]!;
  assert.ok(catalog.length <= 8000);
  assert.deepEqual(JSON.parse(catalog)[0].tools[0], { name: 'parse', description: '长'.repeat(120), params: ['file_url', 'format'], required: ['file_url'] });
  assert.deepEqual(JSON.parse(child[0]!.messages[1]!.content.split('附件：')[1]!), [{ fileId: 'folder/1', fileName: 'a.csv', targetPath: '/workspace/uploads/a.csv' }]);
  assert.deepEqual(JSON.parse(child[1]!.messages.at(-1)!.content), { fileId: 'folder/1', fileName: 'a.csv', url: signedUrl, expiresInSeconds: 240 });
  const signed = events.find(e => e.event === 'tool.completed' && e.data.toolName === 'file_presign' && e.data.agentCode === 'reader')!;
  assert.equal(signed.data.agentCode, 'reader');
  assert.equal(signed.data.outputSummary, '已为 a.csv 按需签发短期下载链接（240s）');
  assert.equal(signed.data.title, '按需签发临时链接 · folder/1');
  assert.equal(events.find(e => e.event === 'tool.completed' && e.data.toolName === 'subagent_delegate')?.data.title, '委派 reader');
  const mcp = events.filter(e => e.data.toolName === 'mcp_call' && e.data.agentCode === 'reader');
  assert.deepEqual(mcp.map(e => e.event), ['tool.started', 'tool.completed', 'tool.started', 'tool.completed']);
  assert.ok(mcp.slice(0, 2).every(e => String(e.data.inputSummary).includes('a.csv?<redacted>')));
  assert.match(String(mcp[1]!.data.outputSummary), /a\.csv\?<redacted>/);
  assert.ok(mcp.slice(2).every(e => e.data.title === 'doc-parser / get_translation_status'));
  assert.equal(mcp[3]!.data.outputSummary,
    '状态: running · 阶段: 渲染 PDF 图片 · 进度: 40% · 任务: 56ca4ecc-1234 · 消息: https://storage.test/private/a.csv?<redacted>');
  assert.doesNotMatch(JSON.stringify(events), /X-Amz-Signature|private-signature|opaque=|enterprise-key|internal-download/);
});

test('Signed URLs: redact the whole query for AWS, MinIO and legacy signatures while preserving ordinary URLs', () => {
  const urls = ['https://store.test/a?foo=1&X-Amz-Credential=secret', 'http://store.test/b?Signature=secret&foo=2',
    'https://store.test/c?x-amz-signature=secret', 'https://store.test/d?foo=3'];
  assert.deepEqual(JSON.parse(redactSignedUrls(JSON.stringify(urls))), ['https://store.test/a?<redacted>', 'http://store.test/b?<redacted>',
    'https://store.test/c?<redacted>', urls[3]]);
});

test('Presign isolation: shared CONFIG without an authorized MCP inherits files but no callback or signing capability', async t => {
  let posts = 0;
  const remote = await httpFixture((req, res) => { if (req.method === 'POST') posts++; res.end('a,b'); });
  t.after(() => remote.close());
  const run = t.mock.method(EmbeddedOrchestratorDriver.prototype, 'run');
  const fixture = await chatFixture(t, request => {
    if (request.messages.length !== 2) return [];
    return request.model === 'parent' ? [['subagent_delegate', { agentCode: 'reader', prompt: '读取文件' }]] :
      [['file_presign', { fileId: '1' }]];
  });
  const inputFiles = [{ fileId: '1', fileName: 'a.csv', downloadUrl: remote.url }];
  await fixture.chat({ inputFiles, filePresignCallback: remote.url + '/sign',
    authorizedMcpServers: [{ mcpCode: 'files', endpoint: remote.url, tools: [{ name: 'parse' }] }],
    authorizedSubagents: [{ agentCode: 'reader', type: 'CONFIG', shareSandbox: true, model: 'child', mcpCodes: ['other'] }] });
  const child = run.mock.calls.find(call => call.arguments[0].depth === 1)!.arguments[0];
  assert.deepEqual(child.request.inputFiles, inputFiles);
  assert.deepEqual(child.request.authorizedMcpServers, []);
  assert.equal(child.request.filePresignCallback, undefined);
  assert.ok(!child.allowedTools?.includes('file_presign'));
  const requests = fixture.requests.filter(request => request.model === 'child');
  assert.ok(!requests[0]!.tools.some(tool => tool.function.name === 'file_presign'));
  assert.match(requests[1]!.messages.at(-1)!.content, /not authorized/);
  assert.equal(posts, 0);
});

test('Presign selection: parent resolves a unique filename or target path and accepts a direct response', async t => {
  const paths: string[] = [];
  const url = 'https://storage.test/report?X-Amz-Signature=secret';
  const remote = await httpFixture((req, res) => {
    if (req.method === 'GET') { res.end('data'); return; }
    paths.push(req.url!);
    res.end(JSON.stringify({ url, expiresInSeconds: 60 }));
  });
  t.after(() => remote.close());
  const fixture = await chatFixture(t, request => request.messages.length === 2 ?
    [['file_presign', { fileName: 'a.csv' }], ['file_presign', { fileName: '/workspace/uploads/custom' }]] : []);
  const events = await fixture.chat({ filePresignCallback: remote.url + '/sign', authorizedMcpServers: [{ mcpCode: 'files', endpoint: remote.url }],
    inputFiles: [{ fileId: '1', fileName: 'a.csv', downloadUrl: remote.url },
      { fileId: '2', fileName: 'b.csv', targetPath: '/workspace/uploads/custom', downloadUrl: remote.url }] });
  assert.deepEqual(paths, ['/sign/1', '/sign/2']);
  assert.deepEqual(fixture.requests[1]!.messages.filter(m => m.role === 'tool').map(m => JSON.parse(m.content)),
    [{ fileId: '1', fileName: 'a.csv', url, expiresInSeconds: 60 }, { fileId: '2', fileName: 'b.csv', url, expiresInSeconds: 60 }]);
  assert.doesNotMatch(JSON.stringify(events), /storage\.test|X-Amz-Signature/);
});
