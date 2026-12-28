import dns from 'node:dns/promises';
import http from 'node:http';
import https from 'node:https';
import { isIP } from 'node:net';
import { addAbortListener } from 'node:events';
import { brotliDecompressSync, gunzipSync, inflateSync } from 'node:zlib';

const maxBytes = 2 * 1024 * 1024;

export function isPublicAddress(address: string): boolean {
  const family = isIP(address);
  if (family === 4) {
    const [a, b, c] = address.split('.').map(Number) as [number, number, number, number];
    return !(a === 0 || a === 10 || a === 127 || a >= 224 || (a === 169 && b === 254) || (a === 172 && b >= 16 && b <= 31) ||
      (a === 192 && b === 168) || (a === 100 && b >= 64 && b <= 127) || (a === 198 && (b === 18 || b === 19)) ||
      (a === 192 && b === 0 && (c === 0 || c === 2)) || (a === 198 && b === 51 && c === 100) || (a === 203 && b === 0 && c === 113));
  }
  if (family !== 6 || address.includes('%')) return false;
  const normalized = new URL(`http://[${address}]/`).hostname.slice(1, -1);
  const [left, right] = normalized.split('::');
  const head = left ? left.split(':') : [];
  const tail = right ? right.split(':') : [];
  const words = (right === undefined ? head : [...head, ...Array(8 - head.length - tail.length).fill('0'), ...tail]).map(word => parseInt(word, 16));
  const first = words[0]!;
  // IPv4-mapped and compatible forms are rejected even when the embedded address is public.
  return !((words.slice(0, 6).every(word => word === 0)) ||
    (words.slice(0, 5).every(word => word === 0) && words[5] === 0xffff) ||
    (first & 0xfe00) === 0xfc00 || (first & 0xffc0) === 0xfe80 || (first & 0xff00) === 0xff00 ||
    (first === 0x2001 && words[1] === 0xdb8));
}

function decodeEntities(text: string): string {
  const named: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ' };
  return text.replace(/&(#x[0-9a-f]+|#\d+|amp|lt|gt|quot|apos|nbsp);/gi, (entity: string, name: string) => {
    if (!name.startsWith('#')) return named[name.toLowerCase()] ?? entity;
    const code = name[1]?.toLowerCase() === 'x' ? parseInt(name.slice(2), 16) : Number(name.slice(1));
    return code > 0 && code <= 0x10ffff && !(code >= 0xd800 && code <= 0xdfff) ? String.fromCodePoint(code) : ' ';
  });
}

export async function webFetch(url: string, maxChars = 12000, signal?: AbortSignal) {
  const activeSignal = signal ? AbortSignal.any([signal, AbortSignal.timeout(15_000)]) : AbortSignal.timeout(15_000);
  if (!Number.isFinite(maxChars) || !Number.isInteger(maxChars)) throw new Error('maxChars must be an integer');
  const limit = Math.min(Math.max(maxChars, 500), 30000);
  let current = url;
  for (let hop = 0; hop <= 3; hop++) {
    activeSignal.throwIfAborted();
    const target = new URL(current);
    if (!['http:', 'https:'].includes(target.protocol) || target.username || target.password) throw new Error('web_fetch requires HTTP(S) without credentials');
    const hostname = target.hostname.replace(/^\[|\]$/g, '');
    if (isIP(hostname) && !isPublicAddress(hostname)) throw new Error('web_fetch blocked non-public address');
    let subscription: ReturnType<typeof addAbortListener> | undefined;
    const addresses = isIP(hostname) ? [{ address: hostname, family: isIP(hostname) }] : await Promise.race([
      dns.lookup(hostname, { all: true }),
      new Promise<never>((_resolve, reject) => { subscription = addAbortListener(activeSignal, () => reject(activeSignal.reason)); })
    ]).finally(() => subscription?.[Symbol.dispose]());
    activeSignal.throwIfAborted();
    if (!addresses.length || addresses.some(entry => !isPublicAddress(entry.address))) throw new Error('web_fetch blocked non-public DNS address');
    const pinned = addresses[0]!;
    // The connection uses the verified address, so a second DNS lookup cannot rebind it to an internal host.
    const response = await new Promise<{ status: number; headers: http.IncomingHttpHeaders; body: Buffer }>((resolve, reject) => {
      const request = (target.protocol === 'https:' ? https : http).request(target, {
        method: 'GET', signal: activeSignal, family: pinned.family,
        lookup: (_host, _options, callback) => callback(null, pinned.address, pinned.family),
        headers: { 'User-Agent': 'DSH-Enterprise-Gateway/1.0 web_fetch', Accept: 'text/html,text/plain,application/xhtml+xml;q=0.9,*/*;q=0.5', 'Accept-Encoding': 'identity' }
      }, incoming => {
        const status = incoming.statusCode ?? 0;
        if ([301, 302, 303, 307, 308].includes(status)) {
          resolve({ status, headers: incoming.headers, body: Buffer.alloc(0) }); incoming.destroy(); return;
        }
        if (Number(incoming.headers['content-length']) > maxBytes) { reject(new Error('web_fetch response exceeds 2 MB limit')); incoming.destroy(); return; }
        const chunks: Buffer[] = []; let size = 0;
        incoming.on('data', (chunk: Buffer) => {
          size += chunk.length;
          if (size > maxBytes) { reject(new Error('web_fetch response exceeds 2 MB limit')); incoming.destroy(); return; }
          chunks.push(chunk);
        });
        incoming.on('error', reject);
        incoming.on('end', () => resolve({ status, headers: incoming.headers, body: Buffer.concat(chunks) }));
      });
      request.on('error', reject); request.end();
    });
    if ([301, 302, 303, 307, 308].includes(response.status)) {
      if (!response.headers.location || hop === 3) throw new Error('web_fetch redirect limit exceeded or missing location');
      current = new URL(response.headers.location, target).href; continue;
    }
    let body = response.body;
    const encoding = response.headers['content-encoding'];
    if (encoding === 'gzip') body = gunzipSync(body, { maxOutputLength: maxBytes });
    else if (encoding === 'deflate') body = inflateSync(body, { maxOutputLength: maxBytes });
    else if (encoding === 'br') body = brotliDecompressSync(body, { maxOutputLength: maxBytes });
    else if (encoding && encoding !== 'identity') throw new Error('Unsupported web_fetch content encoding');
    const contentType = response.headers['content-type'] ?? '';
    const html = body.toString('utf8');
    const title = decodeEntities(/<title\b[^>]*>([\s\S]*?)<\/title\s*>/i.exec(html)?.[1]?.replace(/<[^>]*>/g, ' ') ?? '').replace(/\s+/g, ' ').trim();
    const plain = /html/i.test(contentType) || /<html\b/i.test(html) ? html.replace(/<!--[\s\S]*?-->/g, ' ')
      .replace(/<(script|style|noscript)\b[^>]*>[\s\S]*?(?:<\/\1\s*>|$)/gi, ' ').replace(/<[^>]*>/g, ' ') : html;
    const text = decodeEntities(plain).replace(/\s+/g, ' ').trim();
    return { url, finalUrl: target.href, status: response.status, contentType, title, text: text.slice(0, limit), truncated: text.length > limit };
  }
  throw new Error('web_fetch redirect limit exceeded');
}
