import { EventEmitter } from 'node:events';
import { Readable } from 'node:stream';
import type { IncomingMessage, ServerResponse } from 'node:http';
import type { TestContext } from 'node:test';

type Handler = (req: IncomingMessage, res: ServerResponse) => void;
const transports = new WeakMap<TestContext, Map<string, Handler>>();

/** In-process HTTP unit fixture: exercise real handlers/fetch bodies without requiring a listening socket. */
export function memoryHttpFixture(t: TestContext, handler: Handler): { url: string; close(): Promise<void> } {
  let handlers = transports.get(t);
  if (!handlers) {
    handlers = new Map();
    transports.set(t, handlers);
    const routes = handlers;
    t.mock.method(globalThis, 'fetch', async (input: string | URL | Request, init?: RequestInit) => {
      const request = new Request(input, init);
      request.signal.throwIfAborted();
      const url = new URL(request.url);
      const route = routes.get(url.origin);
      if (!route) throw new Error(`Unexpected test HTTP request: ${url.origin}`);
      const body = Buffer.from(await request.arrayBuffer());
      const req = Object.assign(Readable.from(body.length ? [body] : []), {
        url: url.pathname + url.search, method: request.method, headers: Object.fromEntries(request.headers.entries())
      }) as IncomingMessage;
      return await new Promise<Response>((resolve, reject) => {
        const chunks: Buffer[] = [];
        const headers = new Headers();
        const res = new EventEmitter() as ServerResponse;
        const abort = (): void => { res.destroyed = true; res.emit('close'); reject(new Error('Request aborted')); };
        request.signal.addEventListener('abort', abort, { once: true });
        Object.assign(res, {
          statusCode: 200, destroyed: false, writableEnded: false, writableLength: 0, headersSent: false,
          setHeader(name: string, value: string) { headers.set(name, value); return res; },
          writeHead(status: number, values?: Record<string, string>) {
            res.statusCode = status;
            for (const [name, value] of Object.entries(values ?? {})) headers.set(name, value);
            Object.assign(res, { headersSent: true }); return res;
          },
          flushHeaders() { Object.assign(res, { headersSent: true }); },
          write(value: string | Uint8Array) { chunks.push(Buffer.from(value)); return true; },
          end(value?: string | Uint8Array) {
            if (value !== undefined) chunks.push(Buffer.from(value));
            Object.assign(res, { writableEnded: true });
            request.signal.removeEventListener('abort', abort);
            if (request.redirect === 'error' && [301, 302, 303, 307, 308].includes(res.statusCode)) reject(new TypeError('Redirect rejected'));
            else resolve(new Response(res.statusCode === 204 ? null : Buffer.concat(chunks), { status: res.statusCode, headers }));
            res.emit('finish'); res.emit('close'); return res;
          },
          destroy() { abort(); return res; }
        });
        Promise.resolve(route(req, res)).catch(reject);
      });
    });
  }
  const url = `http://memory-fixture-${handlers.size + 1}.test`;
  handlers.set(url, handler);
  return { url, async close() { handlers.delete(url); } };
}
