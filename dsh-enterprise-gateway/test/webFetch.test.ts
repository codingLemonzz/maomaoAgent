import test from 'node:test';
import assert from 'node:assert/strict';
import dns from 'node:dns/promises';
import http from 'node:http';
import { gzipSync } from 'node:zlib';
import { isPublicAddress, webFetch } from '../src/tools/webFetch.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import { httpFixture, temporaryDirectory, token, issuer, jwtSecret } from './helpers.js';

test('web_fetch: IPv4/IPv6, mapped IPv6, metadata, alternate IP encodings and unsafe URLs are blocked', async t => {
  for (const ip of ['0.0.0.0', '0.1.2.3', '10.1.2.3', '127.1.2.3', '172.16.0.1', '172.31.255.255', '192.168.0.1',
    '169.254.169.254', '100.64.0.1', '100.127.255.255', '224.0.0.1', '240.0.0.1', '255.255.255.255', '::', '::1',
    'fc00::1', 'fdff::1', 'fe80::1', 'febf::1', 'ff02::1', '::ffff:127.0.0.1', '::ffff:7f00:1', '::ffff:8.8.8.8']) assert.equal(isPublicAddress(ip), false, ip);
  for (const ip of ['8.8.8.8', '1.1.1.1', '93.184.216.34', '172.15.255.255', '172.32.0.0', '100.128.0.0', '2001:4860:4860::8888', '2606:4700:4700::1111']) assert.equal(isPublicAddress(ip), true, ip);
  const request = t.mock.method(http, 'request', () => { throw new Error('Network must not be reached'); });
  for (const url of ['http://127.0.0.1', 'http://2130706433', 'http://0x7f000001', 'http://0177.0.0.1', 'http://169.254.169.254/latest/meta-data',
    'http://[::1]', 'http://[::ffff:127.0.0.1]', 'http://[fc00::1]', 'http://user:pass@8.8.8.8', 'file:///etc/passwd', 'ftp://8.8.8.8']) {
    await assert.rejects(webFetch(url), /blocked|HTTP\(S\)/);
  }
  t.mock.method(dns, 'lookup', async () => [{ address: '8.8.8.8', family: 4 }, { address: '10.0.0.1', family: 4 }]);
  await assert.rejects(webFetch('http://mixed-dns.test'), /non-public DNS/);
  assert.equal(request.mock.callCount(), 0);
  await assert.rejects(webFetch('http://8.8.8.8', 1.5), /integer/);
  await assert.rejects(webFetch('http://8.8.8.8', 1000, AbortSignal.abort()), /abort/i);
});

test('web_fetch: DNS is pinned, redirects are rechecked, HTML cleaned and response limits enforced', async t => {
  let requests = 0; let lookups = 0;
  const remote = await httpFixture((req, res) => {
    assert.ok(req.headers['user-agent']?.includes('DSH-Enterprise-Gateway'));
    assert.equal(req.headers['x-internal-user-token'], undefined);
    if (req.url === '/redirect') { res.writeHead(302, { Location: '/html' }).end(); return; }
    if (req.url === '/metadata') { res.writeHead(302, { Location: 'http://169.254.169.254/latest' }).end(); return; }
    if (req.url === '/dns-private') { res.writeHead(302, { Location: 'http://private.test/page' }).end(); return; }
    if (req.url === '/loop') { res.writeHead(302, { Location: '/loop' }).end(); return; }
    if (req.url === '/large-header') { res.writeHead(200, { 'Content-Length': String(2 * 1024 * 1024 + 1) }).end(); return; }
    if (req.url === '/large-stream') { res.writeHead(200); res.write(Buffer.alloc(1024 * 1024 + 1)); res.end(Buffer.alloc(1024 * 1024)); return; }
    if (req.url === '/compressed-bomb') { res.writeHead(200, { 'Content-Encoding': 'gzip' }).end(gzipSync(Buffer.alloc(2 * 1024 * 1024 + 1))); return; }
    if (req.url === '/long') { res.writeHead(200, { 'Content-Type': 'text/plain' }).end('x'.repeat(31000)); return; }
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }).end('<html><head><title>示例 &amp; 标题</title><style>css secret</style></head><body><script>js secret</script><noscript>fallback secret</noscript><!-- hidden --><h1>你好&nbsp;世界</h1><p>&lt;正文&gt; &#65; &#x1F600;</p></body></html>');
  });
  const originalRequest = http.request;
  t.mock.method(dns, 'lookup', async (hostname: string) => { lookups++; return [{ address: hostname === 'private.test' ? '192.168.1.2' : '8.8.8.8', family: 4 }]; });
  t.mock.method(http, 'request', (target: URL, options: http.RequestOptions, callback: (incoming: http.IncomingMessage) => void) => {
    requests++;
    assert.equal(options.family, 4);
    assert.ok(options.lookup);
    options.lookup('public.test', { family: 4 }, (error, address, family) => {
      assert.equal(error, null); assert.equal(address, '8.8.8.8'); assert.equal(family, 4);
    });
    // Test transport redirects the pinned public connection to the local fixture only.
    return originalRequest(new URL(target.pathname, remote.url), { ...options, lookup: undefined, family: 4 }, callback);
  });
  try {
    const result = await webFetch('http://public.test/redirect');
    assert.equal(result.url, 'http://public.test/redirect'); assert.equal(result.finalUrl, 'http://public.test/html');
    assert.equal(result.status, 200); assert.equal(result.title, '示例 & 标题');
    assert.equal(result.text, '示例 & 标题 你好 世界 <正文> A 😀'); assert.equal(result.truncated, false);
    assert.equal(requests, 2); assert.equal(lookups, 2);
    for (const path of ['/metadata', '/dns-private']) {
      const before: number = requests;
      await assert.rejects(webFetch('http://public.test' + path), /blocked/); assert.equal(requests, before + 1);
    }
    const beforeLoop = requests; await assert.rejects(webFetch('http://public.test/loop'), /redirect limit/); assert.equal(requests, beforeLoop + 4);
    for (const path of ['/large-header', '/large-stream']) await assert.rejects(webFetch('http://public.test' + path), /2 MB/);
    await assert.rejects(webFetch('http://public.test/compressed-bomb'), /larger than|buffer|size/i);
    const short = await webFetch('http://public.test/long', 1); assert.equal(short.text.length, 500); assert.equal(short.truncated, true);
    assert.equal((await webFetch('http://public.test/long')).text.length, 12000);
    assert.equal((await webFetch('http://public.test/long', 100000)).text.length, 30000);
  } finally { await remote.close(); }
});

test('web_fetch: environment/driver switches and allowedTools gate both advertisement and attempted dispatch', async t => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const sandbox = await provider.create('101', 'web'); const jwt = token('web');
  const previous = process.env.WEB_FETCH_ENABLED;
  try {
    for (const [setting, option, allowedTools, enabled] of [
      [undefined, undefined, undefined, true], ['false', undefined, undefined, false], ['0', undefined, undefined, false],
      ['false', true, undefined, true], [undefined, false, undefined, false], [undefined, true, ['file_read'], false],
      [undefined, true, ['web_fetch'], true]
    ] as const) {
      if (setting === undefined) delete process.env.WEB_FETCH_ENABLED; else process.env.WEB_FETCH_ENABLED = setting;
      let step = 0;
      const mock = t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
        const payload = JSON.parse(String(init.body)); step++;
        assert.equal(payload.tools.some((tool: { function: { name: string } }) => tool.function.name === 'web_fetch'), enabled);
        if (step === 2) assert.match(payload.messages.at(-1).content, enabled ? /blocked non-public/ : /not authorized/);
        return new Response(`data: ${JSON.stringify({ choices: [{ delta: step === 1 ? { tool_calls: [{ index: 0, id: 'fetch-1', function: { name: 'web_fetch', arguments: '{"url":"http://127.0.0.1"}' } }] } : { content: 'done' }, finish_reason: step === 1 ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
      });
      await new EmbeddedOrchestratorDriver({ apiKey: 'fixture-key', webFetchEnabled: option }).run({ sessionId: 'web', jwt,
        claims: verifyInternalJwt(jwt, 'web', { secret: jwtSecret, issuer }), sandbox, sandboxProvider: provider, signal: new AbortController().signal,
        emit: () => undefined, allowedTools: allowedTools ? [...allowedTools] : undefined,
        request: { prompt: 'read web', executionMode: 'READ_ONLY', mainAgent: {}, inputFiles: [], authorizedSkills: [], authorizedMcpServers: [], authorizedSubagents: [] } });
      assert.equal(step, 2); mock.mock.restore();
    }
    // Skill-level and request-level webFetchAllowed gating.
    delete process.env.WEB_FETCH_ENABLED;
    for (const [webFetchAllowed, skills, enabled] of [
      [false, [], false],
      [true, [], true],
      [undefined, [{ skillKey: 'data-analysis', skillMd: '# da', allowWebFetch: false }], false],
      [undefined, [{ skillKey: 'cn-web-search', skillMd: '# ws', allowWebFetch: true }], true]
    ] as const) {
      let step = 0;
      const mock = t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
        const payload = JSON.parse(String(init.body)); step++;
        assert.equal(payload.tools.some((tool: { function: { name: string } }) => tool.function.name === 'web_fetch'), enabled);
        if (step === 2) assert.match(payload.messages.at(-1).content, enabled ? /blocked non-public/ : /not authorized/);
        return new Response(`data: ${JSON.stringify({ choices: [{ delta: step === 1 ? { tool_calls: [{ index: 0, id: 'fetch-1', function: { name: 'web_fetch', arguments: '{"url":"http://127.0.0.1"}' } }] } : { content: 'done' }, finish_reason: step === 1 ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
      });
      await new EmbeddedOrchestratorDriver({ apiKey: 'fixture-key' }).run({ sessionId: 'web', jwt,
        claims: verifyInternalJwt(jwt, 'web', { secret: jwtSecret, issuer }), sandbox, sandboxProvider: provider, signal: new AbortController().signal,
        emit: () => undefined,
        request: { prompt: 'read web', executionMode: 'READ_ONLY', webFetchAllowed, mainAgent: {}, inputFiles: [],
          authorizedSkills: [...skills], authorizedMcpServers: [], authorizedSubagents: [] } });
      assert.equal(step, 2); mock.mock.restore();
    }
  } finally { if (previous === undefined) delete process.env.WEB_FETCH_ENABLED; else process.env.WEB_FETCH_ENABLED = previous; await provider.close(); await temp.cleanup(); }
});
