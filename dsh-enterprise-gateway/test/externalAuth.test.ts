import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { buildOutboundAuthHeaders } from '../src/auth/outboundAuth.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import { parseChatRequest } from '../src/server.js';
import { SubagentRouter } from '../src/subagents/SubagentRouter.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { createMockExternalA2aServer } from '../src/testing/mockExternalA2aServer.js';
import { sseMessages } from '../src/transport.js';
import { httpFixture, issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';
import type { McpServer, OutboundAuth, SubagentConfig } from '../src/types.js';
import type { RunContext } from '../src/harness/HarnessRuntimeDriver.js';

async function externalContext(agents: SubagentConfig[], servers: McpServer[] = []): Promise<{ context: RunContext; close(): Promise<void> }> {
  const temp = await temporaryDirectory();
  const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const jwt = token('external');
  const sandbox = await provider.create('101', 'external');
  const context: RunContext = { sessionId: 'external', jwt, claims: verifyInternalJwt(jwt, 'external', { secret: jwtSecret, issuer }), sandbox, sandboxProvider: provider,
    request: { prompt: '分析销售数据', mainAgent: {}, inputFiles: [], authorizedSkills: [], authorizedMcpServers: servers, authorizedSubagents: agents },
    signal: new AbortController().signal, emit: () => undefined };
  context.request = parseChatRequest(context.request);
  return { context, async close() { await provider.close(); await temp.cleanup(); } };
}

test('Outbound auth: Bearer/custom header, API key/default header and user JWT compose without exposing secrets in errors', () => {
  assert.deepEqual(buildOutboundAuthHeaders({ authType: 'NONE', authHeader: '', authSecret: '' }, 'user-jwt'), {});
  assert.deepEqual(buildOutboundAuthHeaders({ authType: 'BEARER', authSecret: 'service-secret', passUserJwt: true }, 'user-jwt'), { Authorization: 'Bearer service-secret', 'X-Internal-User-Token': 'user-jwt' });
  assert.deepEqual(buildOutboundAuthHeaders({ authType: 'BEARER', authHeader: 'X-Service-Auth', authSecret: 'service-secret' }, ''), { 'X-Service-Auth': 'Bearer service-secret' });
  assert.deepEqual(buildOutboundAuthHeaders({ authType: 'API_KEY', authSecret: 'api-secret' }, ''), { 'X-API-Key': 'api-secret' });
  assert.deepEqual(buildOutboundAuthHeaders({ authType: 'API_KEY', authHeader: 'X-ERP-Key', authSecret: 'api-secret', passUserJwt: true }, 'user-jwt'), { 'X-ERP-Key': 'api-secret', 'X-Internal-User-Token': 'user-jwt' });
  assert.deepEqual(buildOutboundAuthHeaders({ authType: 'INTERNAL_JWT' }, 'user-jwt'), { 'X-Internal-User-Token': 'user-jwt' });
  const secret = 'sensitive-first-line\nsensitive-second-line';
  assert.throws(() => buildOutboundAuthHeaders({ authType: 'BEARER', authSecret: secret }, ''), error => error instanceof Error && !error.message.includes('sensitive'));
});

test('Chat validation: accepts both MCP subagent modes and rejects invalid outbound credentials for Agent/MCP resources', () => {
  const direct = { agentCode: 'direct', type: 'EXTERNAL', protocol: 'MCP', endpoint: 'http://localhost:8788', authType: 'API_KEY', authSecret: 'key', passUserJwt: true };
  assert.equal(parseChatRequest({ prompt: 'test', authorizedSubagents: [direct] }).authorizedSubagents[0]?.endpoint, direct.endpoint);
  assert.doesNotThrow(() => parseChatRequest({ prompt: 'test', authorizedMcpServers: [{ mcpCode: 'erp', endpoint: direct.endpoint }], authorizedSubagents: [{ agentCode: 'ref', type: 'EXTERNAL', protocol: 'MCP', mcpCode: 'erp', toolName: 'query' }] }));
  assert.throws(() => parseChatRequest({ prompt: 'test', authorizedSubagents: [{ agentCode: 'bad', type: 'EXTERNAL', protocol: 'MCP' }] }), /endpoint or/);
  assert.throws(() => parseChatRequest({ prompt: 'test', authorizedSubagents: [{ ...direct, transport: 'STDIO' }] }), /transport/);
  for (const invalid of [{ authType: 'BASIC' }, { authType: 7 }, { authHeader: 7 }, { authSecret: 7 }, { authHeader: 'X-Invalid\nHeader' }, { authType: 'BEARER' }, { authType: 'API_KEY', authSecret: '' }]) {
    assert.throws(() => parseChatRequest({ prompt: 'test', authorizedSubagents: [{ ...direct, authType: 'NONE', authSecret: undefined, ...invalid }] }), /outbound|Outbound/);
    assert.throws(() => parseChatRequest({ prompt: 'test', authorizedMcpServers: [{ mcpCode: 'erp', endpoint: direct.endpoint, ...invalid }] }), /outbound|Outbound/);
  }
});

test('EXTERNAL MCP: direct endpoint discovers first tool with API key + JWT, explicit tool and authorized references still work', async () => {
  let expectedJwt = '';
  const calls: { method: string; name?: string; prompt?: string }[] = [];
  const headers: { apiKey: string | string[] | undefined; jwt: string | string[] | undefined }[] = [];
  const remote = await httpFixture((req, res) => {
    headers.push({ apiKey: req.headers['x-service-key'], jwt: req.headers['x-internal-user-token'] });
    if (req.headers['x-service-key'] !== 'mcp-service-key' || req.headers['x-internal-user-token'] !== expectedJwt) { res.writeHead(401).end(); return; }
    if (req.method === 'DELETE') { res.writeHead(204).end(); return; }
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const rpc = JSON.parse(body) as { id?: string; method: string; params?: { name?: string; arguments?: { prompt?: string } } };
      calls.push({ method: rpc.method, name: rpc.params?.name, prompt: rpc.params?.arguments?.prompt });
      if (rpc.method === 'notifications/initialized') { res.writeHead(202).end(); return; }
      const result = rpc.method === 'initialize' ? { protocolVersion: '2025-03-26', capabilities: {}, serverInfo: { name: 'auth-mcp', version: '1' } } :
        rpc.method === 'tools/list' ? { tools: [{ name: 'first-tool' }, { name: 'second-tool' }] } : { content: [{ type: 'text', text: `handled:${rpc.params?.name}:${rpc.params?.arguments?.prompt}` }] };
      res.writeHead(200, { 'Content-Type': 'application/json', 'Mcp-Session-Id': 'auth-session' }).end(JSON.stringify({ jsonrpc: '2.0', id: rpc.id, result }));
    });
  });
  const fixture = await externalContext([
    { agentCode: 'direct', type: 'EXTERNAL', protocol: 'MCP', endpoint: remote.url, authType: 'API_KEY', authHeader: 'X-Service-Key', authSecret: 'mcp-service-key', passUserJwt: true },
    { agentCode: 'explicit', type: 'EXTERNAL', protocol: 'MCP', endpoint: remote.url, toolName: 'second-tool', authType: 'API_KEY', authHeader: 'X-Service-Key', authSecret: 'mcp-service-key', passUserJwt: true },
    { agentCode: 'reference', type: 'EXTERNAL', protocol: 'MCP', mcpCode: 'registered', toolName: 'registered-tool', passUserJwt: true }
  ], [{ mcpCode: 'registered', endpoint: remote.url, authType: 'API_KEY', authHeader: 'X-Service-Key', authSecret: 'mcp-service-key' }]);
  expectedJwt = fixture.context.jwt;
  try {
    const router = new SubagentRouter(fixture.context, new EmbeddedOrchestratorDriver({ mode: 'mock' }));
    assert.match(await router.dispatch('direct', 'direct prompt'), /handled:first-tool:direct prompt/);
    assert.match(await router.dispatch('explicit', 'explicit prompt'), /handled:second-tool:explicit prompt/);
    assert.match(await router.dispatch('reference', 'reference prompt'), /handled:registered-tool:reference prompt/);
    assert.equal(calls.filter(call => call.method === 'tools/list').length, 1);
    assert.deepEqual(calls.filter(call => call.method === 'tools/call').map(({ name, prompt }) => ({ name, prompt })), [
      { name: 'first-tool', prompt: 'direct prompt' }, { name: 'second-tool', prompt: 'explicit prompt' }, { name: 'registered-tool', prompt: 'reference prompt' }
    ]);
    assert.ok(headers.length > 10); assert.ok(headers.every(header => header.apiKey === 'mcp-service-key' && header.jwt === expectedJwt));
  } finally { await fixture.close(); await remote.close(); }
});

test('Mock A2A: public Agent Card/health, Bearer + verified JWT, stream/send and router rejection on wrong Bearer', async () => {
  const mock = createMockExternalA2aServer({ jwt: { secret: jwtSecret, issuer }, authType: 'BEARER', authSecret: 'a2a-service-secret' });
  mock.server.listen(0, '127.0.0.1'); await once(mock.server, 'listening'); const address = mock.server.address(); assert.ok(address && typeof address !== 'string');
  const url = `http://127.0.0.1:${address.port}`;
  const fixture = await externalContext([
    { agentCode: 'valid', type: 'EXTERNAL', protocol: 'A2A', endpoint: url, authType: 'BEARER', authSecret: 'a2a-service-secret', passUserJwt: true },
    { agentCode: 'wrong', type: 'EXTERNAL', protocol: 'A2A', endpoint: url, authType: 'BEARER', authSecret: 'wrong-secret', passUserJwt: true }
  ]);
  try {
    assert.deepEqual(await fetch(url + '/health').then(response => response.json()), { status: 'ok' });
    const card = await fetch(url + '/.well-known/agent.json').then(response => response.json()) as { name: string; description: string; url: string; version: string; capabilities: { streaming: boolean }; skills: unknown[]; securitySchemes: { serviceAuth: { scheme: string } } };
    assert.ok(card.name && card.description && card.version); assert.equal(card.url, url + '/'); assert.equal(card.capabilities.streaming, true); assert.equal(card.skills.length, 1);
    assert.equal(card.securitySchemes.serviceAuth.scheme, 'bearer'); assert.ok(!JSON.stringify(card).includes('a2a-service-secret'));
    const router = new SubagentRouter(fixture.context, new EmbeddedOrchestratorDriver({ mode: 'mock' }));
    await assert.rejects(router.dispatch('wrong', 'protected task'), /HTTP 401/);
    const summary = JSON.parse(await router.dispatch('valid', 'protected task')) as { metadata: { identity: { verified: boolean; userId: string; deptId: string } } };
    assert.deepEqual(summary.metadata.identity, { verified: true, userId: '101', deptId: '20', sessionId: 'external' });
    const rpc = { jsonrpc: '2.0', id: 'demo-1', method: 'message/stream', params: { message: { role: 'user', parts: [{ kind: 'text', text: 'demo' }] }, metadata: { sessionId: 'external' } } };
    const headers = { 'Content-Type': 'application/json', Authorization: 'Bearer a2a-service-secret', 'X-Internal-User-Token': fixture.context.jwt };
    assert.equal((await fetch(url, { method: 'POST', headers: { ...headers, 'X-Internal-User-Token': '' }, body: JSON.stringify(rpc) })).status, 401);
    assert.equal((await fetch(url, { method: 'POST', headers: { ...headers, 'X-Internal-User-Token': token('external', { iat: 1, exp: 2 }) }, body: JSON.stringify(rpc) })).status, 401);
    assert.equal((await fetch(url, { method: 'POST', headers, body: JSON.stringify({ ...rpc, params: { ...rpc.params, metadata: { sessionId: 'wrong-session' } } }) })).status, 403);
    const response = await fetch(url, { method: 'POST', headers, body: JSON.stringify(rpc) });
    const events = []; for await (const event of sseMessages(response)) events.push(JSON.parse(event.data) as { id: string; result: { status: { state: string }; metadata?: { identity: { userId: string } } } });
    assert.equal(events.length, 2); assert.equal(events[0]?.result.status.state, 'working'); assert.equal(events[1]?.result.status.state, 'completed'); assert.equal(events[1]?.result.metadata?.identity.userId, '101');
    const sent = await fetch(url, { method: 'POST', headers, body: JSON.stringify({ ...rpc, method: 'message/send' }) }).then(response => response.json()) as { result: { metadata: { identity: { deptId: string } } } };
    assert.equal(sent.result.metadata.identity.deptId, '20');
  } finally { await fixture.close(); await mock.close(); }
});

test('Mock A2A: custom API-key header and signed session claim work without A2A metadata', async () => {
  const mock = createMockExternalA2aServer({ jwt: { secret: jwtSecret, issuer }, authType: 'API_KEY', authHeader: 'X-Demo-Key', authSecret: 'demo-key' });
  mock.server.listen(0, '127.0.0.1'); await once(mock.server, 'listening'); const address = mock.server.address(); assert.ok(address && typeof address !== 'string'); const url = `http://127.0.0.1:${address.port}`;
  try {
    const rpc = { jsonrpc: '2.0', id: 2, method: 'message/send', params: { message: { role: 'user', parts: [{ kind: 'text', text: 'demo' }] } } };
    const headers = { 'Content-Type': 'application/json', 'X-Demo-Key': 'demo-key', 'X-Internal-User-Token': token('api-demo', { deptId: null }) };
    assert.equal((await fetch(url, { method: 'POST', headers: { ...headers, 'X-Demo-Key': 'wrong' }, body: JSON.stringify(rpc) })).status, 401);
    const response = await fetch(url, { method: 'POST', headers, body: JSON.stringify(rpc) }); assert.equal(response.status, 200);
    const result = await response.json() as { result: { metadata: { identity: { userId: string; deptId: null; sessionId: string } } } };
    assert.deepEqual(result.result.metadata.identity, { verified: true, userId: '101', deptId: null, sessionId: 'api-demo' });
  } finally { await mock.close(); }
});

test('EXTERNAL HTTP_SSE: custom Bearer header and user JWT arrive together', async () => {
  let expectedJwt = '';
  const remote = await httpFixture((req, res) => {
    if (req.headers['x-service-auth'] !== 'Bearer http-secret' || req.headers['x-internal-user-token'] !== expectedJwt) { res.writeHead(401).end(); return; }
    req.resume(); res.writeHead(200, { 'Content-Type': 'text/event-stream' }); res.end('event: session.completed\ndata: {"result":"authorized"}\n\n');
  });
  const fixture = await externalContext([{ agentCode: 'legacy', type: 'EXTERNAL', protocol: 'HTTP_SSE', endpoint: remote.url,
    authType: 'BEARER', authHeader: 'X-Service-Auth', authSecret: 'http-secret', passUserJwt: true }]);
  expectedJwt = fixture.context.jwt;
  try { assert.match(await new SubagentRouter(fixture.context, new EmbeddedOrchestratorDriver({ mode: 'mock' })).dispatch('legacy', 'task'), /authorized/); }
  finally { await fixture.close(); await remote.close(); }
});
