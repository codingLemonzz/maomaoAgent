import test from 'node:test';
import assert from 'node:assert/strict';
import { DynamicSkillRegistry } from '../src/skills/DynamicSkillRegistry.js';
import { DynamicMcpClient } from '../src/mcp/DynamicMcpClient.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { SubagentRouter } from '../src/subagents/SubagentRouter.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { httpFixture, temporaryDirectory, token, issuer, jwtSecret } from './helpers.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import type { ChatRequest, EventType } from '../src/types.js';
import type { RunContext } from '../src/harness/HarnessRuntimeDriver.js';

test('Skill registry: progressive disclosure and authorization checks', () => {
  const events: string[] = [];
  const registry = new DynamicSkillRegistry([{ skillKey: 'data-analysis', description: 'Analyze data', whenToUse: 'CSV', skillMd: 'SECRET FULL INSTRUCTIONS' }], event => events.push(event));
  assert.ok(!JSON.stringify(registry.catalog()).includes('SECRET')); assert.equal(events.length, 0);
  assert.equal(registry.load('data-analysis').skillMd, 'SECRET FULL INSTRUCTIONS'); assert.deepEqual(events, ['skill.loaded']);
  assert.throws(() => registry.load('unauthorized'), /not authorized/);
});
test('MCP Streamable HTTP: initializes, forwards JWT/session ID, calls tools and deletes session', async () => {
  const methods: string[] = []; const jwt = token('mcp'); let deleted = false;
  const remote = await httpFixture((req, res) => {
    assert.equal(req.headers['x-internal-user-token'], jwt);
    if (req.method === 'DELETE') { deleted = true; res.writeHead(204).end(); return; }
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const rpc = JSON.parse(body) as { id?: string; method: string; params?: { name: string } }; methods.push(rpc.method);
      if (rpc.method === 'notifications/initialized') { res.writeHead(202).end(); return; }
      if (rpc.method !== 'initialize') assert.equal(req.headers['mcp-session-id'], 'mcp-session');
      res.setHeader('Content-Type', 'application/json'); res.setHeader('Mcp-Session-Id', 'mcp-session');
      res.end(JSON.stringify({ jsonrpc: '2.0', id: rpc.id, result: rpc.method === 'initialize' ? { protocolVersion: '2025-03-26', capabilities: {}, serverInfo: { name: 'fixture', version: '1' } } : { content: [{ type: 'text', text: rpc.params?.name }] } }));
    });
  });
  try {
    const client = new DynamicMcpClient([{ mcpCode: 'erp', endpoint: remote.url, passUserJwt: true }], jwt);
    const value = await client.call('erp', 'revenue', {}, new AbortController().signal);
    assert.deepEqual(value, { content: [{ type: 'text', text: 'revenue' }] }); assert.equal(deleted, true);
    assert.deepEqual(methods, ['initialize', 'notifications/initialized', 'tools/call']);
    await assert.rejects(client.call('hidden', 'revenue', {}, new AbortController().signal), /not authorized/);
  } finally { await remote.close(); }
});
test('MCP legacy SSE: endpoint discovery, initialized notification, correlated response and JWT forwarding', async () => {
  const jwt = token('legacy'); let stream: import('node:http').ServerResponse | undefined;
  const remote = await httpFixture((req, res) => {
    assert.equal(req.headers['x-internal-user-token'], jwt);
    assert.equal(req.headers['x-legacy-key'], 'legacy-api-key');
    if (req.method === 'GET') { stream = res; res.writeHead(200, { 'Content-Type': 'text/event-stream' }); res.write('event: endpoint\ndata: /messages\n\n'); return; }
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const rpc = JSON.parse(body) as { id?: string; method: string };
      res.writeHead(202).end();
      if (rpc.id) stream?.write(`event: message\ndata: ${JSON.stringify({ jsonrpc: '2.0', id: rpc.id, result: rpc.method === 'initialize' ? { capabilities: {} } : { tools: [{ name: 'lookup' }] } })}\n\n`);
    });
  });
  try {
    const client = new DynamicMcpClient([{ mcpCode: 'legacy', endpoint: remote.url + '/sse', transport: 'SSE', passUserJwt: true, authType: 'API_KEY', authHeader: 'X-Legacy-Key', authSecret: 'legacy-api-key' }], jwt);
    assert.deepEqual(await client.listTools('legacy', new AbortController().signal), { tools: [{ name: 'lookup' }] });
  } finally { await remote.close(); }
});
test('Embedded LLM: streamed tool-call fragments execute a real script and feed the result into the next turn', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const observed: Record<string, unknown>[] = []; const events: EventType[] = [];
  const remote = await httpFixture((req, res) => {
    assert.equal(req.headers.authorization, 'Bearer fixture-key'); assert.equal(req.url, '/v1/chat/completions');
    let body = ''; req.on('data', chunk => { body += String(chunk); }); req.on('end', () => {
      const payload = JSON.parse(body) as Record<string, unknown>; observed.push(payload); res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      const event = (data: unknown): void => { res.write(`data: ${JSON.stringify(data)}\n\n`); };
      if (observed.length === 1) {
        const args = JSON.stringify({ argv: [process.execPath, '-e', "require('fs').writeFileSync('outputs/llm.txt','generated');console.log('done')"] });
        event({ choices: [{ delta: { tool_calls: [{ index: 0, id: 'call-1', function: { name: 'script_exec', arguments: args.slice(0, 25) } }] } }] });
        event({ choices: [{ delta: { tool_calls: [{ index: 0, function: { arguments: args.slice(25) } }] }, finish_reason: 'tool_calls' }], usage: { prompt_tokens: 20, completion_tokens: 10 } });
      } else {
        assert.ok(JSON.stringify(payload.messages).includes('done'));
        event({ choices: [{ delta: { content: '报告已生成。' }, finish_reason: 'stop' }], usage: { prompt_tokens: 30, completion_tokens: 5 } });
      }
      res.end('data: [DONE]\n\n');
    });
  });
  try {
    const sandbox = await provider.create('101', 'llm'); const jwt = token('llm');
    const result = await new EmbeddedOrchestratorDriver({ apiKey: 'fixture-key', baseUrl: remote.url + '/v1' }).run({
      sessionId: 'llm', claims: verifyInternalJwt(jwt, 'llm', { secret: jwtSecret, issuer }), jwt, sandbox, sandboxProvider: provider, signal: new AbortController().signal,
      request: { prompt: '生成报告', mainAgent: {}, inputFiles: [], authorizedSkills: [], authorizedMcpServers: [], authorizedSubagents: [] }, emit: event => { events.push(event); }
    });
    assert.equal(result.text, '报告已生成。'); assert.equal(result.promptTokens, 50); assert.equal(result.completionTokens, 15);
    assert.equal((await sandbox.readFile('outputs/llm.txt')).toString(), 'generated'); assert.ok(events.includes('script.output')); assert.equal(observed.length, 2);
  } finally { await provider.close(); await remote.close(); await temp.cleanup(); }
});
test('CONFIG subagent: new context, capability intersection, separate sandbox and cleanup', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  try {
    const parent = await provider.create('101', 'parent'); const jwt = token('parent'); let child: RunContext | undefined;
    const request: ChatRequest = { prompt: 'parent prompt', mainAgent: {}, inputFiles: [], authorizedSkills: [{ skillKey: 'allowed', skillMd: 'allowed' }, { skillKey: 'hidden', skillMd: 'hidden' }],
      authorizedMcpServers: [{ mcpCode: 'erp', endpoint: 'http://localhost:1' }], authorizedSubagents: [{ agentCode: 'child', type: 'CONFIG', shareSandbox: false, skillKeys: ['allowed', 'not-granted'], mcpCodes: [], allowedTools: ['file_read', 'mcp_call'] }] };
    const context: RunContext = { sessionId: 'parent', claims: verifyInternalJwt(jwt, 'parent', { secret: jwtSecret, issuer }), jwt, sandbox: parent, sandboxProvider: provider,
      request, emit: () => undefined, signal: new AbortController().signal, allowedTools: ['file_read'] };
    const router = new SubagentRouter(context, { mode: 'spy', async run(received) { child = received; return { text: 'child result', promptTokens: 0, completionTokens: 0 }; } });
    assert.equal(await router.dispatch('child', 'isolated task'), 'child result'); assert.ok(child); assert.notEqual(child.sandbox.workspacePath, parent.workspacePath);
    assert.equal(child.request.prompt, 'isolated task'); assert.deepEqual(child.allowedTools, ['file_read']); assert.deepEqual(child.request.authorizedSkills.map(skill => skill.skillKey), ['allowed']);
    assert.deepEqual(child.request.authorizedMcpServers, []); assert.deepEqual(child.request.authorizedSubagents, []);
    await assert.rejects(child.sandbox.readFile('anything'), /destroyed/);
    await assert.rejects(router.dispatch('unauthorized', 'task'), /not authorized/);
  } finally { await provider.close(); await temp.cleanup(); }
});
