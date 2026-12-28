import { createHmac } from 'node:crypto';
import { createServer, type IncomingMessage, type ServerResponse } from 'node:http';
import { once } from 'node:events';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { UserClaims } from '../src/types.js';
export const jwtSecret = 'test-enterprise-internal-jwt-secret-32-bytes';
export const issuer = 'test-java-control-plane';
export function token(sessionId: string, changes: Partial<UserClaims> = {}): string {
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from(JSON.stringify({ userId: '101', deptId: '20', roleIds: [1, '2'], sessionId, traceId: 'trace-1', iat: now, exp: now + 300, iss: issuer, ...changes })).toString('base64url');
  return `${header}.${payload}.${createHmac('sha256', jwtSecret).update(`${header}.${payload}`).digest('base64url')}`;
}
export async function temporaryDirectory(): Promise<{ root: string; cleanup(): Promise<void> }> {
  // All test-created files stay inside the authorized gateway path.
  const root = await mkdtemp(join(process.cwd(), '.test-'));
  return { root, cleanup: () => rm(root, { recursive: true, force: true }) };
}
export async function httpFixture(handler: (req: IncomingMessage, res: ServerResponse) => void): Promise<{ url: string; close(): Promise<void> }> {
  const server = createServer(handler); server.listen(0, '127.0.0.1'); await once(server, 'listening');
  const address = server.address(); if (!address || typeof address === 'string') throw new Error('No address');
  return { url: `http://127.0.0.1:${address.port}`, close: async () => { server.closeAllConnections(); await new Promise<void>(resolve => server.close(() => resolve())); } };
}
