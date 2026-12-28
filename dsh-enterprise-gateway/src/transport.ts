import { httpUrl } from './types.js';

/** Redact before clipping trace summaries, since the signature may be the last query parameter. */
export function redactSignedUrls(text: string): string {
  return text.replace(/(https?:\/\/[^\s"<>\\?#]+)\?([^\s"'<>\\]+)/gi, (url, path: string, query: string) =>
    /(?:^|&)(?:X-Amz-(?:Signature|Credential|Security-Token)|Signature)=/i.test(query) ? path + '?<redacted>' : url);
}

export interface SseMessage { event: string; data: string }
export async function* sseMessages(response: Response, maxBytes = 4 * 1024 * 1024): AsyncGenerator<SseMessage> {
  if (!response.ok) throw new Error(`Remote HTTP ${response.status}`);
  if (!response.body) throw new Error('Remote response has no body');
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let bytes = 0;
  try {
    while (true) {
      const next = await reader.read();
      if (next.done) break;
      bytes += next.value.byteLength;
      if (bytes > maxBytes) throw new Error('Remote SSE response too large');
      buffer += decoder.decode(next.value, { stream: true });
      // Normalize CRLF only after full lines arrive (a CR may end a network chunk).
      let match: RegExpExecArray | null;
      while ((match = /\r?\n\r?\n/.exec(buffer)) !== null) {
        const frame = buffer.slice(0, match.index);
        buffer = buffer.slice(match.index + match[0].length);
        let event = 'message';
        const data: string[] = [];
        for (const line of frame.split(/\r?\n/)) {
          if (line.startsWith('event:')) event = line.slice(6).trimStart();
          if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''));
        }
        if (data.length) yield { event, data: data.join('\n') };
      }
    }
  } finally { await reader.cancel().catch(() => undefined); reader.releaseLock(); }
}
export async function readRemoteJson(response: Response): Promise<unknown> {
  if (!response.ok) throw new Error(`Remote HTTP ${response.status}`);
  const chunks: Uint8Array[] = [];
  let size = 0;
  for await (const chunk of response.body ?? []) {
    size += chunk.length;
    if (size > 4 * 1024 * 1024) throw new Error('Remote JSON response too large');
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString('utf8')) as unknown;
}
export function rpcResult(value: unknown): unknown {
  if (!value || typeof value !== 'object') throw new Error('Invalid JSON-RPC response');
  const record = value as Record<string, unknown>;
  if (record.error) throw new Error(`Remote JSON-RPC error: ${redactSignedUrls(JSON.stringify(record.error)).slice(0, 1024)}`);
  return record.result;
}
export async function postRpc(endpoint: string, method: string, params: unknown, headers: Record<string, string>, signal: AbortSignal,
  onProgress?: (value: unknown) => void): Promise<unknown> {
  const id = crypto.randomUUID();
  const response = await fetch(httpUrl(endpoint), { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream', ...headers },
    body: JSON.stringify({ jsonrpc: '2.0', id, method, params }), signal, redirect: 'error' });
  if (!response.headers.get('content-type')?.includes('text/event-stream')) return rpcResult(await readRemoteJson(response));
  let result: unknown;
  let matched = false;
  for await (const message of sseMessages(response)) {
    if (message.data === '[DONE]') break;
    const value = JSON.parse(message.data) as Record<string, unknown>;
    onProgress?.(value);
    if (value.id === id) { result = rpcResult(value); matched = true; if (method !== 'message/stream') break; }
    // A2A tasks may send multiple same-id status/artifact results before final status.
    const task = value.result as Record<string, unknown> | undefined;
    const status = task?.status as Record<string, unknown> | undefined;
    if (task?.kind === 'message' || task?.final === true || ['completed', 'failed', 'canceled', 'rejected'].includes(String(status?.state))) break;
  }
  if (!matched) throw new Error('Remote SSE ended without a correlated JSON-RPC result');
  return result;
}
