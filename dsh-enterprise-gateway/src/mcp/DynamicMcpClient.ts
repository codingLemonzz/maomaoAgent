import type { McpServer } from '../types.js';
import { httpUrl } from '../types.js';
import { postRpc, readRemoteJson, rpcResult, sseMessages } from '../transport.js';
import { buildOutboundAuthHeaders } from '../auth/outboundAuth.js';

/** Each operation owns an initialized MCP session and tears it down after the result. */
export class DynamicMcpClient {
  constructor(private readonly servers: readonly McpServer[], private readonly jwt: string) {}
  async call(mcpCode: string, toolName: string, args: Record<string, unknown>, signal: AbortSignal): Promise<unknown> {
    return this.request(mcpCode, 'tools/call', { name: toolName, arguments: args }, signal);
  }
  async listTools(mcpCode: string, signal: AbortSignal): Promise<unknown> { return this.request(mcpCode, 'tools/list', {}, signal); }
  private async request(mcpCode: string, method: string, params: unknown, parentSignal: AbortSignal): Promise<unknown> {
    const server = this.servers.find(item => item.mcpCode === mcpCode);
    if (!server) throw new Error(`MCP server is not authorized: ${mcpCode}`);
    const signal = AbortSignal.any([parentSignal, AbortSignal.timeout(120_000)]);
    const headers = buildOutboundAuthHeaders(server, this.jwt);
    const initialize = { protocolVersion: '2025-03-26', capabilities: {}, clientInfo: { name: 'dsh-enterprise-gateway', version: '0.1.0' } };
    if (server.transport !== 'SSE') {
      const response = await fetch(httpUrl(server.endpoint), { method: 'POST', headers: { ...headers, 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' },
        body: JSON.stringify({ jsonrpc: '2.0', id: 'initialize', method: 'initialize', params: initialize }), signal, redirect: 'error' });
      const sessionId = response.headers.get('mcp-session-id');
      if (sessionId) headers['Mcp-Session-Id'] = sessionId;
      headers['MCP-Protocol-Version'] = '2025-03-26';
      try {
        if (response.headers.get('content-type')?.includes('text/event-stream')) {
          let initialized = false;
          for await (const message of sseMessages(response)) {
            const value = JSON.parse(message.data) as Record<string, unknown>;
            if (value.id === 'initialize') { rpcResult(value); initialized = true; break; }
          }
          if (!initialized) throw new Error('MCP initialize response missing');
        } else rpcResult(await readRemoteJson(response));
        const notified = await fetch(httpUrl(server.endpoint), { method: 'POST', headers: { ...headers, 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' },
          body: JSON.stringify({ jsonrpc: '2.0', method: 'notifications/initialized' }), signal, redirect: 'error' });
        await notified.body?.cancel();
        if (!notified.ok) throw new Error(`MCP initialized notification failed: HTTP ${notified.status}`);
        return await postRpc(server.endpoint, method, params, headers, signal);
      } finally {
        if (sessionId) await fetch(httpUrl(server.endpoint), { method: 'DELETE', headers, signal: AbortSignal.timeout(5000), redirect: 'error' }).then(r => r.body?.cancel()).catch(() => undefined);
      }
    }
    const controller = new AbortController();
    const legacySignal = AbortSignal.any([signal, controller.signal]);
    const pending = new Map<string, { resolve: (value: unknown) => void; reject: (error: unknown) => void }>();
    let endpointResolve!: (value: string) => void;
    let endpointReject!: (error: unknown) => void;
    const endpointReady = new Promise<string>((resolve, reject) => { endpointResolve = resolve; endpointReject = reject; });
    const read = (async () => {
      try {
        const response = await fetch(httpUrl(server.endpoint), { headers: { ...headers, Accept: 'text/event-stream' }, signal: legacySignal, redirect: 'error' });
        for await (const message of sseMessages(response)) {
          if (message.event === 'endpoint') {
            const url = new URL(message.data, server.endpoint);
            if (url.origin !== new URL(server.endpoint).origin) throw new Error('MCP SSE endpoint origin mismatch');
            endpointResolve(url.toString());
          } else {
            const value = JSON.parse(message.data) as Record<string, unknown>;
            const entry = pending.get(String(value.id));
            if (entry) { pending.delete(String(value.id)); try { entry.resolve(rpcResult(value)); } catch (error) { entry.reject(error); } }
          }
        }
        throw new Error('MCP SSE stream closed');
      } catch (error) { endpointReject(error); for (const entry of pending.values()) entry.reject(error); pending.clear(); }
    })();
    try {
      const endpoint = await endpointReady;
      const send = async (rpcMethod: string, rpcParams: unknown, notification = false): Promise<unknown> => {
        const id = crypto.randomUUID();
        const answer = notification ? Promise.resolve(undefined) : new Promise<unknown>((resolve, reject) => pending.set(id, { resolve, reject }));
        // Observe rejection while waiting for the HTTP acknowledgement.
        void answer.catch(() => undefined);
        const response = await fetch(httpUrl(endpoint), { method: 'POST', headers: { ...headers, 'Content-Type': 'application/json' },
          body: JSON.stringify({ jsonrpc: '2.0', ...(notification ? {} : { id }), method: rpcMethod, params: rpcParams }), signal: legacySignal, redirect: 'error' });
        await response.body?.cancel();
        if (!response.ok) throw new Error(`MCP SSE send failed: HTTP ${response.status}`);
        return answer;
      };
      await send('initialize', initialize);
      await send('notifications/initialized', undefined, true);
      return await send(method, params);
    } finally { controller.abort(); await read; }
  }
}
