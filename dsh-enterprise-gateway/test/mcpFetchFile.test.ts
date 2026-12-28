import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import {
  collectAuthorizedFetchHosts,
  mcpFetchFile,
  normalizeOutputTargetPath
} from '../src/tools/mcpFetchFile.js';

test('collectAuthorizedFetchHosts 从已授权 MCP/外部子 Agent 自动推导主机白名单', () => {
  const hosts = collectAuthorizedFetchHosts(
    [{ mcpCode: 'doc-parser', endpoint: 'http://192.0.2.56:8003/mcp', transport: 'STREAMABLE_HTTP' }],
    [{ agentCode: 'ext-1', type: 'EXTERNAL', protocol: 'A2A', endpoint: 'https://agent.example.internal:8443/a2a' }],
    'minio.example.internal, http://192.0.2.99:9000'
  );
  assert.equal(hosts.has('192.0.2.56'), true);
  assert.equal(hosts.has('agent.example.internal'), true);
  assert.equal(hosts.has('minio.example.internal'), true);
  assert.equal(hosts.has('192.0.2.99'), true);
  assert.equal(hosts.has('192.0.2.208'), false);
});

test('normalizeOutputTargetPath 规范化输出路径并拦截穿越', () => {
  assert.deepEqual(normalizeOutputTargetPath('report.pdf', 'http://192.0.2.56:8002/a/b.pdf'), {
    sandboxPath: '/workspace/outputs/report.pdf',
    fileName: 'report.pdf'
  });
  assert.deepEqual(normalizeOutputTargetPath(undefined, 'http://192.0.2.56:8002/files/25B04%20Note.pdf'), {
    sandboxPath: '/workspace/outputs/25B04 Note.pdf',
    fileName: '25B04 Note.pdf'
  });
  assert.throws(() => normalizeOutputTargetPath('../uploads/evil.pdf', 'http://192.0.2.56:8002/a.pdf'));
});

test('mcpFetchFile 允许代拉已授权 MCP 同主机不同端口的二进制与 Markdown 产物，拒绝未授权主机与跨主机重定向', async () => {
  const root = mkdtempSync(join(tmpdir(), 'mcp-fetch-test-'));
  const provider = new LocalIsolatedSandboxProvider({ root });
  const sandbox = await provider.create('u1', 's1');
  const mcpServers = [{ mcpCode: 'doc-parser', endpoint: 'http://192.0.2.56:8003/mcp', transport: 'STREAMABLE_HTTP' as const }];
  const allowedHosts = collectAuthorizedFetchHosts(mcpServers, [], '');
  try {
    const pdfBytes = Buffer.from('%PDF-1.7\nhello-world');
    const res = await mcpFetchFile({
      url: 'http://192.0.2.56:8002/agent/jobs/j1/files/c0/0/demo.pdf',
      targetPath: 'outputs/demo.pdf',
      sandbox,
      allowedHosts,
      mcpServers,
      jwt: 'test-jwt',
      signal: new AbortController().signal,
      fetchImpl: async () => new Response(pdfBytes, { status: 200, headers: { 'content-type': 'application/pdf' } })
    });
    assert.equal(res.ok, true);
    assert.equal(res.sandboxPath, '/workspace/outputs/demo.pdf');
    assert.equal(res.size, pdfBytes.length);
    assert.equal(res.previewText, undefined);
    assert.equal((await sandbox.readFile('/workspace/outputs/demo.pdf')).equals(pdfBytes), true);

    const mdRes = await mcpFetchFile({
      url: 'http://192.0.2.56:8002/agent/jobs/j1/files/full.md',
      sandbox,
      allowedHosts,
      mcpServers,
      jwt: 'test-jwt',
      signal: new AbortController().signal,
      fetchImpl: async () => new Response('# 解析结论\n一切正常', { status: 200, headers: { 'content-type': 'text/markdown; charset=utf-8' } })
    });
    assert.equal(mdRes.sandboxPath, '/workspace/outputs/full.md');
    assert.match(mdRes.previewText ?? '', /解析结论/);

    await assert.rejects(
      () => mcpFetchFile({
        url: 'http://192.0.2.208:3306/secret',
        sandbox,
        allowedHosts,
        mcpServers,
        jwt: 'test-jwt',
        signal: new AbortController().signal,
        fetchImpl: async () => new Response('nope', { status: 200 })
      }),
      /not in authorized MCP\/subagent hosts/
    );

    await assert.rejects(
      () => mcpFetchFile({
        url: 'http://192.0.2.56:8002/redirect',
        sandbox,
        allowedHosts,
        mcpServers,
        jwt: 'test-jwt',
        signal: new AbortController().signal,
        fetchImpl: async () => new Response(null, { status: 302, headers: { location: 'http://169.254.169.254/latest/meta-data/' } })
      }),
      /not in authorized MCP\/subagent hosts/
    );
  } finally {
    await provider.close();
    rmSync(root, { recursive: true, force: true });
  }
});
