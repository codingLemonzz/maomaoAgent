import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, mkdir, readdir, readFile, symlink, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { SkillPackageManager } from '../src/skills/SkillPackageManager.js';
import { DynamicSkillRegistry } from '../src/skills/DynamicSkillRegistry.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { SubagentRouter } from '../src/subagents/SubagentRouter.js';
import { parseChatRequest } from '../src/server.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import type { RunContext } from '../src/harness/HarnessRuntimeDriver.js';
import type { AuthorizedSkill } from '../src/types.js';
import { httpFixture, temporaryDirectory, token, issuer, jwtSecret } from './helpers.js';
import { zip } from './fixtures/zip.js';

test('Skill packages: hash verification, authenticated download, persistent cache hits, races and byte-derived keys', async () => {
  const temp = await temporaryDirectory(); const jwt = token('skills'); let downloads = 0;
  const archive = zip([{ name: 'SKILL.md', data: '# Skill' }, { name: 'scripts/run.py', data: 'print(42)', method: 8 }]);
  const hash = createHash('sha256').update(archive).digest('hex');
  const remote = await httpFixture((req, res) => {
    downloads++; assert.equal(req.headers['x-internal-user-token'], jwt);
    if (req.url === '/redirect') { res.writeHead(302, { Location: '/package' }).end(); return; }
    res.end(archive);
  });
  const skill: AuthorizedSkill = { skillKey: 'data-analysis', skillMd: '# Skill', packageUrl: remote.url + '/package', packageSha256: hash };
  const signal = new AbortController().signal;
  try {
    const manager = new SkillPackageManager(join(temp.root, 'cache'));
    await assert.rejects(manager.ensureCached({ ...skill, packageSha256: '0'.repeat(64) }, jwt, signal), /SHA-256 mismatch/);
    assert.deepEqual(await readdir(temp.root), []);
    const [first, raced] = await Promise.all([manager.ensureCached(skill, jwt, signal), manager.ensureCached(skill, jwt, signal)]);
    assert.deepEqual(first, raced); assert.equal(first.cacheDir, join(temp.root, 'cache', hash));
    assert.deepEqual(first.files, ['SKILL.md', 'scripts/run.py']);
    const beforeHit = downloads;
    assert.deepEqual(await new SkillPackageManager(join(temp.root, 'cache')).ensureCached(skill, jwt, signal), first);
    assert.equal(downloads, beforeHit);
    assert.deepEqual(await manager.ensureCached({ ...skill, packageSha256: undefined }, jwt, signal), first);
    const beforeSecond = downloads;
    await manager.ensureCached({ ...skill, packageSha256: undefined }, jwt, signal); assert.equal(downloads, beforeSecond);
    await assert.rejects(manager.ensureCached({ ...skill, packageSha256: undefined, packageUrl: remote.url + '/redirect' }, jwt, signal), /fetch failed/);
    assert.deepEqual(await readdir(join(temp.root, 'cache')), [hash]);
    await assert.rejects(manager.ensureCached({ ...skill, packageUrl: undefined }, jwt, signal), /URL is required/);
    await assert.rejects(manager.ensureCached(skill, jwt, AbortSignal.abort()), /abort/i);
  } finally { await remote.close(); await temp.cleanup(); }
});

test('Skill mounting: read-only files, refresh, symlink skipping, input validation and output isolation', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: join(temp.root, 'sandboxes') });
  try {
    const source = join(temp.root, 'cache'); await mkdir(join(source, 'scripts'), { recursive: true });
    await writeFile(join(source, '.ready'), '[]'); await writeFile(join(source, 'scripts/a.py'), 'print(1)');
    await symlink(join(temp.root, 'sandboxes'), join(source, 'link'));
    const sandbox = await provider.create('101', 'mount');
    assert.deepEqual(await sandbox.mountSkillFiles('data-analysis', source), ['scripts/a.py']);
    assert.equal((await lstat(join(sandbox.workspacePath, '.skills/data-analysis/scripts/a.py'))).mode & 0o777, 0o444);
    assert.equal((await lstat(join(sandbox.workspacePath, '.skills/data-analysis/scripts'))).mode & 0o777, 0o555);
    for (const path of ['.skills', '.skills/new', '/workspace/.skills/data-analysis/scripts/a.py', './.skills/new']) {
      await assert.rejects(sandbox.writeFile(path, 'bad'), /Cannot modify read-only skill directory/);
    }
    await assert.rejects(sandbox.removeFile('.skills/data-analysis/scripts/a.py'), /read-only/);
    assert.equal((await sandbox.readFile('.skills/data-analysis/scripts/a.py')).toString(), 'print(1)');
    assert.equal((await sandbox.listFiles('.skills/data-analysis/scripts'))[0]?.name, 'a.py');
    assert.deepEqual(await sandbox.collectOutputFiles(), []);
    await writeFile(join(source, 'scripts/a.py'), 'print(2)');
    await sandbox.mountSkillFiles('data-analysis', source);
    assert.equal((await sandbox.readFile('.skills/data-analysis/scripts/a.py')).toString(), 'print(2)');
    for (const key of ['../bad', 'Upper', 'with_space', 'a/b', '']) await assert.rejects(sandbox.mountSkillFiles(key, source), /Invalid skill key/);
    await symlink(source, join(sandbox.workspacePath, '.skills/evil'));
    await assert.rejects(sandbox.mountSkillFiles('evil', source), /symlink/);
  } finally { await provider.close(); await temp.cleanup(); }
});

test('skill_load: mounts only on demand, hides internal URL, executes bundled Python and denies skill writes', { timeout: 15000 }, async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: join(temp.root, 'sandboxes') });
  const archive = zip([{ name: 'scripts/report.py', data: 'from pathlib import Path\nPath("outputs/report.txt").write_text("skill result")\nprint("bundled python succeeded")' }]);
  let downloads = 0; let step = 0; const events: { event: string; data: Record<string, unknown> }[] = [];
  const remote = await httpFixture((req, res) => { downloads++; assert.equal(req.headers['x-internal-user-token'], tokenValue); res.end(archive); });
  const sandbox = await provider.create('101', 'e2e'); const tokenValue = token('e2e');
  const skill: AuthorizedSkill = { skillKey: 'report', skillMd: '# Report', packageUrl: remote.url + '/private-package', hasScripts: true, fileCount: 1,
    packageSha256: createHash('sha256').update(archive).digest('hex') };
  const model = await httpFixture((req, res) => {
    let body = ''; req.on('data', chunk => { body += chunk; }); req.on('end', () => {
      const payload = JSON.parse(body); step++;
      assert.equal(body.includes(remote.url), false);
      let calls: { name: string; arguments: string }[] = [];
      if (step === 1) {
        assert.match(payload.messages[0].content, /"hasScripts":true,"hasPackage":true/);
        assert.equal(downloads, 0);
        calls = [{ name: 'skill_load', arguments: '{"skillKey":"report"}' }];
      } else if (step === 2) {
        const loaded = JSON.parse(payload.messages.at(-1).content);
        assert.equal(loaded.baseDir, '/workspace/.skills/report'); assert.deepEqual(loaded.files, ['scripts/report.py']);
        assert.match(loaded.resourceHint, /python3/); assert.equal(loaded.packageUrl, undefined);
        calls = [{ name: 'file_write', arguments: '{"path":".skills/report/scripts/report.py","content":"bad"}' },
          { name: 'script_exec', arguments: JSON.stringify({ argv: ['python3', '.skills/report/scripts/report.py'] }) }];
      } else {
        assert.match(payload.messages.at(-2).content, /Cannot modify read-only skill directory/);
        const executed = JSON.parse(payload.messages.at(-1).content);
        assert.equal(executed.exitCode, 0); assert.match(executed.stdout, /bundled python succeeded/);
      }
      res.setHeader('Content-Type', 'text/event-stream');
      res.end(`data: ${JSON.stringify({ choices: [{ delta: calls.length ? { tool_calls: calls.map((call, index) => ({ index, id: `call-${step}-${index}`, function: call })) } : { content: '完成' },
        finish_reason: calls.length ? 'tool_calls' : 'stop' }] })}\n\ndata: [DONE]\n\n`);
    });
  });
  try {
    const manager = new SkillPackageManager(join(temp.root, 'cache'));
    const context: RunContext = { sessionId: 'e2e', jwt: tokenValue, claims: verifyInternalJwt(tokenValue, 'e2e', { secret: jwtSecret, issuer }), sandbox,
      sandboxProvider: provider, signal: new AbortController().signal, emit: (event, data) => { events.push({ event, data }); },
      request: { prompt: '生成报告', mainAgent: {}, inputFiles: [], authorizedSkills: [skill], authorizedMcpServers: [], authorizedSubagents: [] } };
    const result = await new EmbeddedOrchestratorDriver({ apiKey: 'fixture-key', baseUrl: model.url, packageManager: manager }).run(context);
    assert.equal(result.text, '完成'); assert.equal(downloads, 1); assert.equal(step, 3);
    assert.equal((await sandbox.readFile('outputs/report.txt')).toString(), 'skill result');
    assert.deepEqual((await sandbox.collectOutputFiles()).map(file => file.sandboxPath), ['/workspace/outputs/report.txt']);
    const loaded = events.find(event => event.event === 'skill.loaded'); assert.equal(loaded?.data.baseDir, '/workspace/.skills/report'); assert.equal(loaded?.data.fileCount, 1);
    assert.equal(JSON.stringify(events).includes(remote.url), false);
    const registry = new DynamicSkillRegistry([skill], () => undefined);
    assert.equal(registry.load('report').packageUrl, undefined);
    assert.equal('packageUrl' in await registry.loadAsync('report'), false);
    await assert.rejects(registry.loadAsync('hidden'), /not authorized/);
    for (const shareSandbox of [true, false]) {
      context.request.authorizedSubagents = [{ agentCode: 'child', type: 'CONFIG', shareSandbox, skillKeys: ['report'], allowedTools: ['skill_load'] }];
      const childDriver = new EmbeddedOrchestratorDriver({ mode: 'mock', packageManager: manager });
      await new SubagentRouter(context, childDriver).dispatch('child', '加载技能');
    }
    assert.equal(downloads, 1);
    assert.equal(events.filter(event => event.event === 'skill.loaded' && event.data.fileCount === 1).length, 3);
  } finally { await model.close(); await remote.close(); await provider.close(); await temp.cleanup(); }
});

test('Skill metadata: optional SHA-256, hasScripts and fileCount are strictly validated', () => {
  const skill = { skillKey: 'sample', skillMd: '# Skill', packageSha256: 'a'.repeat(64), hasScripts: false, fileCount: 0 };
  assert.deepEqual(parseChatRequest({ prompt: 'test', authorizedSkills: [skill] }).authorizedSkills[0], skill);
  for (const invalid of [{ packageSha256: 'A'.repeat(64) }, { packageSha256: 'a'.repeat(63) }, { packageSha256: null },
    { hasScripts: 1 }, { fileCount: -1 }, { fileCount: 1.5 }, { fileCount: '2' }]) {
    assert.throws(() => parseChatRequest({ prompt: 'test', authorizedSkills: [{ ...skill, ...invalid }] }), { status: 400 });
  }
});
