import { createServer, type Server } from 'node:http';
import { randomUUID, timingSafeEqual } from 'node:crypto';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { verifyInternalJwt, type JwtOptions } from '../auth/internalJwt.js';
import { buildOutboundAuthHeaders } from '../auth/outboundAuth.js';
import { readBody } from '../server.js';
import { HttpError, httpUrl, type OutboundAuth, type UserClaims } from '../types.js';

export interface MockExternalA2aOptions extends OutboundAuth {
  jwt: JwtOptions; requireUserJwt?: boolean; publicUrl?: string; name?: string; description?: string;
}

/** A real HTTP endpoint for discovery and enterprise dual-auth integration, with deterministic task output. */
export function createMockExternalA2aServer(options: MockExternalA2aOptions): { server: Server; close(): Promise<void> } {
  if (Buffer.byteLength(options.jwt.secret) < 32 || !options.jwt.issuer) throw new Error('Mock A2A requires a >=32-byte internal JWT secret and issuer');
  const serviceHeaders = buildOutboundAuthHeaders(options, '');
  if (options.publicUrl) httpUrl(options.publicUrl);
  const server = createServer(async (req, res) => {
    let id: string | number | null = null;
    try {
      const path = new URL(req.url ?? '/', 'http://localhost').pathname;
      if (req.method === 'GET' && path === '/health') {
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ status: 'ok' })); return;
      }
      if (req.method === 'GET' && path === '/.well-known/agent.json') {
        const address = server.address();
        const url = options.publicUrl ?? `http://127.0.0.1:${address && typeof address !== 'string' ? address.port : 8788}/`;
        const securitySchemes: Record<string, unknown> = {};
        const security: Record<string, string[]> = {};
        if (options.authType === 'BEARER' || options.authType === 'API_KEY') {
          securitySchemes.serviceAuth = options.authType === 'BEARER' && (!options.authHeader || options.authHeader.toLowerCase() === 'authorization') ?
            { type: 'http', scheme: 'bearer' } : { type: 'apiKey', in: 'header', name: options.authHeader || 'X-API-Key' };
          security.serviceAuth = [];
        }
        if (options.requireUserJwt !== false || options.authType === 'INTERNAL_JWT' || options.passUserJwt === true) {
          securitySchemes.internalJwt = { type: 'apiKey', in: 'header', name: 'X-Internal-User-Token' }; security.internalJwt = [];
        }
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({
          protocolVersion: '0.3.0', preferredTransport: 'JSONRPC', name: options.name ?? '企业 Mock A2A 子 Agent',
          description: options.description ?? '演示服务凭据与员工内部 JWT 双层鉴权，返回已验签的员工和部门身份。', url,
          version: '1.0.0', capabilities: { streaming: true }, defaultInputModes: ['text/plain'], defaultOutputModes: ['text/plain', 'application/json'],
          skills: [{ id: 'enterprise-identity-demo', name: '企业身份校验演示', description: '校验调用员工身份并返回确定性的任务摘要。', tags: ['enterprise', 'auth', 'demo'], examples: ['查询当前员工可见的演示数据'] }],
          ...(Object.keys(securitySchemes).length ? { securitySchemes, security: [security] } : {})
        })); return;
      }
      if (path !== '/') throw new HttpError(404, 'Not found');
      if (req.method !== 'POST') throw new HttpError(405, 'Method not allowed');
      for (const [header, expected] of Object.entries(serviceHeaders)) {
        if (header.toLowerCase() === 'x-internal-user-token') continue; // Signature verification below owns this credential.
        const actual = req.headers[header.toLowerCase()];
        const expectedBytes = Buffer.from(expected);
        const actualBytes = Buffer.from(typeof actual === 'string' ? actual : '');
        if (actualBytes.length !== expectedBytes.length || !timingSafeEqual(actualBytes, expectedBytes)) throw new HttpError(401, 'Invalid service credential');
      }
      if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
      const body = await readBody(req, 256 * 1024);
      if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'Invalid JSON-RPC request');
      const rpc = body as Record<string, unknown>;
      if (rpc.jsonrpc !== '2.0' || !['string', 'number'].includes(typeof rpc.id)) throw new HttpError(400, 'Invalid JSON-RPC request');
      id = rpc.id as string | number;
      if (rpc.method !== 'message/stream' && rpc.method !== 'message/send') {
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32601, message: 'Method not found' } })); return;
      }
      const params = rpc.params as { message?: { role?: string; parts?: { kind?: string; text?: string }[] }; metadata?: { sessionId?: unknown } } | undefined;
      if (!params || params.message?.role !== 'user' || !Array.isArray(params.message.parts) || !params.message.parts.some(part => part?.kind === 'text' && typeof part.text === 'string')) throw new HttpError(400, 'Expected a user message with text parts');
      const prompt = params.message.parts.filter(part => part?.kind === 'text' && typeof part.text === 'string').map(part => part.text).join('\n');
      const header = req.headers['x-internal-user-token'];
      const token = typeof header === 'string' ? header : undefined;
      let claims: UserClaims | undefined;
      if (token) {
        let sessionId = params.metadata?.sessionId;
        // A2A callers need not send session metadata; the signed session claim remains authoritative.
        if (sessionId === undefined) {
          try { sessionId = (JSON.parse(Buffer.from(token.split('.')[1] ?? '', 'base64url').toString()) as { sessionId?: unknown }).sessionId; }
          catch { throw new HttpError(401, 'Invalid internal JWT'); }
        }
        if (typeof sessionId !== 'string') throw new HttpError(401, 'Invalid internal JWT session');
        claims = verifyInternalJwt(token, sessionId, options.jwt);
      } else if (options.requireUserJwt !== false || options.authType === 'INTERNAL_JWT' || options.passUserJwt === true) throw new HttpError(401, 'Missing X-Internal-User-Token');
      const identity = claims ? { verified: true, userId: claims.userId, deptId: claims.deptId, sessionId: claims.sessionId } : { verified: false };
      const taskId = randomUUID();
      const result = { kind: 'task', id: taskId, contextId: claims?.sessionId ?? randomUUID(),
        status: { state: 'completed', timestamp: new Date().toISOString(), message: { kind: 'message', role: 'agent', messageId: randomUUID(), parts: [{ kind: 'text', text: `Mock A2A 已完成：${prompt}` }] } },
        artifacts: [{ artifactId: randomUUID(), name: 'enterprise-demo-result', parts: [{ kind: 'data', data: { prompt, identity } }] }], metadata: { identity } };
      if (rpc.method === 'message/stream') {
        res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8', 'Cache-Control': 'no-cache' });
        res.write(`data: ${JSON.stringify({ jsonrpc: '2.0', id, result: { kind: 'task', id: taskId, contextId: result.contextId, status: { state: 'working' } } })}\n\n`);
        res.end(`data: ${JSON.stringify({ jsonrpc: '2.0', id, result })}\n\n`);
      } else res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ jsonrpc: '2.0', id, result }));
    } catch (error) {
      const status = error instanceof HttpError ? error.status : 500;
      res.writeHead(status, { 'Content-Type': 'application/json' }).end(JSON.stringify({ jsonrpc: '2.0', id,
        error: { code: status === 401 || status === 403 ? -32001 : status === 400 ? -32600 : -32603,
          message: error instanceof HttpError ? error.message : 'Mock A2A internal error' } }));
    }
  });
  return { server, async close() { server.closeAllConnections(); await new Promise<void>(resolve => server.close(() => resolve())); } };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const mock = createMockExternalA2aServer({ jwt: { secret: process.env.INTERNAL_JWT_SECRET ?? '', issuer: process.env.INTERNAL_JWT_ISSUER ?? 'multi-agent-control-plane' },
    authType: (process.env.MOCK_A2A_AUTH_TYPE ?? 'NONE') as OutboundAuth['authType'], authHeader: process.env.MOCK_A2A_AUTH_HEADER, authSecret: process.env.MOCK_A2A_AUTH_SECRET,
    publicUrl: process.env.MOCK_A2A_PUBLIC_URL });
  const port = Number(process.env.MOCK_A2A_PORT ?? 8788);
  mock.server.listen(port, process.env.MOCK_A2A_HOST ?? '127.0.0.1', () => console.log(`Mock A2A listening on port ${port}`));
  for (const signal of ['SIGINT', 'SIGTERM'] as const) process.once(signal, () => { void mock.close().then(() => process.exit(0)); });
}
